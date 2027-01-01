package com.localbrowser.downloader.updater.model

import kotlinx.serialization.Serializable

enum class UpdateChannel(val manifestFile: String, val labelAr: String) {
    STABLE("manifest/stable.json", "مستقرة (Stable)"),
    BETA("manifest/beta.json", "تجريبية (Beta)")
}

@Serializable
data class EnginePackageInfo(
    val id: String,
    val name: String,
    val version: String,
    val packageUrl: String,
    val sizeBytes: Long,
    val sha256: String,
    val signatureEd25519: String,
    val minAppVersionCode: Int = 1,
    val supportedAbis: List<String> = listOf("all"),
    val releaseDate: String = "",
    val changelog: String = "",
    val channel: String = "stable",
    val dependencies: List<String> = emptyList(),
    val updatableWithoutApk: Boolean = true,
    val notes: String = ""
)

@Serializable
data class EngineManifest(
    val schemaVersion: Int = 1,
    val channel: String = "stable",
    val updatedAt: String = "",
    val engines: List<EnginePackageInfo> = emptyList()
)

@Serializable
data class InstalledEngineState(
    val id: String,
    val version: String,
    val previousVersion: String? = null,
    val installedAt: Long = System.currentTimeMillis(),
    val sha256: String = ""
)

data class UpdateCheckItem(
    val packageInfo: EnginePackageInfo,
    val installedVersion: String?,
    val hasUpdate: Boolean,
    val isCompatible: Boolean,
    val compatibilityReason: String? = null
)

data class UpdateResult(
    val engineId: String,
    val success: Boolean,
    val newVersion: String? = null,
    val rolledBack: Boolean = false,
    val message: String
)
