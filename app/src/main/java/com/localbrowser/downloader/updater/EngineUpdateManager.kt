package com.localbrowser.downloader.updater

import com.localbrowser.downloader.updater.model.EngineManifest
import com.localbrowser.downloader.updater.model.EnginePackageInfo
import com.localbrowser.downloader.updater.model.InstalledEngineState
import com.localbrowser.downloader.updater.model.UpdateChannel
import com.localbrowser.downloader.updater.model.UpdateCheckItem
import com.localbrowser.downloader.updater.model.UpdateResult
import com.localbrowser.downloader.updater.security.SignatureVerifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Independent, atomic, signature-verified engine updater.
 * Only holds the PUBLIC verification key — never a private signing key.
 */
class EngineUpdateManager(
    private val enginesRootDir: File,
    private val appVersionCode: Int,
    private val publicKeyHex: String,
    var repositoryBaseUrl: String = DEFAULT_REPO_PLACEHOLDER,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val stateFile = File(enginesRootDir, "installed_state.json")

    @Volatile
    var autoCheckEnabled: Boolean = true

    @Volatile
    var wifiOnlyUpdates: Boolean = true

    @Volatile
    var channel: UpdateChannel = UpdateChannel.STABLE

    val isRepositoryConfigured: Boolean
        get() = repositoryBaseUrl.isNotBlank() && !repositoryBaseUrl.contains("YOUR_GITHUB_USER")

    fun loadInstalledStates(): Map<String, InstalledEngineState> {
        return try {
            if (!stateFile.exists()) return emptyMap()
            val list = json.decodeFromString<List<InstalledEngineState>>(stateFile.readText())
            list.associateBy { it.id }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun saveInstalledStates(states: Map<String, InstalledEngineState>) {
        enginesRootDir.mkdirs()
        stateFile.writeText(json.encodeToString(states.values.toList()))
    }

    suspend fun checkForUpdates(): Result<List<UpdateCheckItem>> = withContext(Dispatchers.IO) {
        if (!isRepositoryConfigured) {
            return@withContext Result.failure(
                IllegalStateException("لم يتم ربط عنوان مستودع التحديثات بعد. حدد رابط GitHub Repository/Pages في الإعدادات.")
            )
        }
        val manifestUrl = "${repositoryBaseUrl.trimEnd('/')}/${channel.manifestFile}"
        return@withContext try {
            val req = Request.Builder().url(manifestUrl).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("فشل جلب Manifest: HTTP ${resp.code}"))
                }
                val body = resp.body?.string() ?: return@withContext Result.failure(IllegalStateException("ملف Manifest فارغ"))
                val manifest = json.decodeFromString<EngineManifest>(body)
                Result.success(evaluateManifest(manifest))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun evaluateManifest(manifest: EngineManifest): List<UpdateCheckItem> {
        val installed = loadInstalledStates()
        return manifest.engines.map { pkg ->
            val current = installed[pkg.id]?.version
            val compatible = pkg.minAppVersionCode <= appVersionCode
            val newer = current == null || compareVersions(pkg.version, current) > 0
            UpdateCheckItem(
                packageInfo = pkg,
                installedVersion = current,
                hasUpdate = newer && compatible,
                isCompatible = compatible,
                compatibilityReason = if (!compatible) "يتطلب إصدار تطبيق أحدث (versionCode >= ${pkg.minAppVersionCode})" else null
            )
        }
    }

    suspend fun installUpdate(pkg: EnginePackageInfo): UpdateResult = withContext(Dispatchers.IO) {
        if (pkg.minAppVersionCode > appVersionCode) {
            return@withContext UpdateResult(
                engineId = pkg.id,
                success = false,
                message = "الإصدار غير متوافق مع نسخة التطبيق الحالية."
            )
        }

        val engineDir = File(enginesRootDir, pkg.id).apply { mkdirs() }
        val stagingFile = File(engineDir, "staging_${pkg.version}.pkg")
        return@withContext try {
            val req = Request.Builder().url(pkg.packageUrl).get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext UpdateResult(pkg.id, false, message = "فشل تنزيل الحزمة: HTTP ${resp.code}")
                }
                val bytes = resp.body?.bytes() ?: return@withContext UpdateResult(pkg.id, false, message = "الحزمة فارغة")
                stagingFile.writeBytes(bytes)
            }
            installLocalPackage(pkg, stagingFile)
        } catch (e: Exception) {
            stagingFile.delete()
            UpdateResult(pkg.id, false, message = e.message ?: "فشل تحديث المحرك")
        }
    }

    /**
     * Verifies SHA-256 + Ed25519 signature, swaps atomically with backup, and rolls back on failure.
     */
    fun installLocalPackage(pkg: EnginePackageInfo, packageFile: File): UpdateResult {
        if (pkg.minAppVersionCode > appVersionCode) {
            return UpdateResult(pkg.id, false, message = "إصدار غير متوافق مع التطبيق.")
        }
        if (!packageFile.exists()) {
            return UpdateResult(pkg.id, false, message = "ملف الحزمة غير موجود.")
        }
        val bytes = packageFile.readBytes()

        // 1. SHA-256 integrity check
        val actualSha = SignatureVerifier.sha256Hex(bytes)
        if (!actualSha.equals(pkg.sha256.trim(), ignoreCase = true)) {
            packageFile.delete()
            return UpdateResult(pkg.id, false, message = "تم رفض الحزمة: فشل التحقق من بصمة SHA-256.")
        }

        // 2. Ed25519 signature check
        if (!SignatureVerifier.verifyEd25519(bytes, pkg.signatureEd25519, publicKeyHex)) {
            packageFile.delete()
            return UpdateResult(pkg.id, false, message = "تم رفض الحزمة: التوقيع الرقمي Ed25519 غير صالح.")
        }

        // 3. Atomic install with backup
        val engineDir = File(enginesRootDir, pkg.id).apply { mkdirs() }
        val activeDir = File(engineDir, "active").apply { mkdirs() }
        val backupDir = File(engineDir, "backup")
        val targetFile = File(activeDir, "package.json")

        val states = loadInstalledStates().toMutableMap()
        val prevState = states[pkg.id]

        return try {
            if (backupDir.exists()) backupDir.deleteRecursively()
            activeDir.copyRecursively(backupDir, overwrite = true)

            targetFile.writeBytes(bytes)
            // Smoke test hook: ensure non-empty file persisted
            check(targetFile.exists() && targetFile.length() == bytes.size.toLong()) {
                "فشل اختبار التحميل بعد التثبيت"
            }

            states[pkg.id] = InstalledEngineState(
                id = pkg.id,
                version = pkg.version,
                previousVersion = prevState?.version,
                sha256 = actualSha
            )
            saveInstalledStates(states)
            UpdateResult(pkg.id, true, newVersion = pkg.version, message = "تم تثبيت التحديث ${pkg.version} بنجاح.")
        } catch (e: Exception) {
            // Automatic rollback
            if (backupDir.exists()) {
                activeDir.deleteRecursively()
                backupDir.copyRecursively(activeDir, overwrite = true)
            }
            UpdateResult(
                engineId = pkg.id,
                success = false,
                rolledBack = true,
                message = "فشل التثبيت وتم الرجوع للإصدار السابق: ${e.message}"
            )
        }
    }

    fun rollback(engineId: String): UpdateResult {
        val engineDir = File(enginesRootDir, engineId)
        val activeDir = File(engineDir, "active")
        val backupDir = File(engineDir, "backup")
        if (!backupDir.exists()) {
            return UpdateResult(engineId, false, message = "لا توجد نسخة احتياطية سابقة للرجوع إليها.")
        }
        return try {
            activeDir.deleteRecursively()
            backupDir.copyRecursively(activeDir, overwrite = true)
            val states = loadInstalledStates().toMutableMap()
            val prev = states[engineId]?.previousVersion ?: "unknown"
            states[engineId] = InstalledEngineState(id = engineId, version = prev, previousVersion = null)
            saveInstalledStates(states)
            UpdateResult(engineId, true, newVersion = prev, rolledBack = true, message = "تم الرجوع إلى الإصدار $prev.")
        } catch (e: Exception) {
            UpdateResult(engineId, false, message = "فشل الرجوع: ${e.message}")
        }
    }

    companion object {
        const val DEFAULT_REPO_PLACEHOLDER = "https://raw.githubusercontent.com/anamohamost1234-beep/engine-repository/main"

        fun compareVersions(v1: String, v2: String): Int {
            val p1 = v1.trimStart('v', 'V').split('.', '-', '+').mapNotNull { it.toIntOrNull() }
            val p2 = v2.trimStart('v', 'V').split('.', '-', '+').mapNotNull { it.toIntOrNull() }
            val len = maxOf(p1.size, p2.size)
            for (i in 0 until len) {
                val a = p1.getOrElse(i) { 0 }
                val b = p2.getOrElse(i) { 0 }
                if (a != b) return a.compareTo(b)
            }
            return 0
        }
    }
}
