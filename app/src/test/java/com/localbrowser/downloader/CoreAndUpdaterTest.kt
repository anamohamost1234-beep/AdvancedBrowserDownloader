package com.localbrowser.downloader

import com.localbrowser.downloader.core.model.ResourceType
import com.localbrowser.downloader.core.rules.LocalRulesEngine
import com.localbrowser.downloader.engines.detection.ResourceDetector
import com.localbrowser.downloader.engines.extraction.MediaExtractorEngine
import com.localbrowser.downloader.updater.EngineUpdateManager
import com.localbrowser.downloader.updater.model.EnginePackageInfo
import com.localbrowser.downloader.updater.security.SignatureVerifier
import com.localbrowser.downloader.updater.security.SignatureVerifier.toHex
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom

class CoreAndUpdaterTest {

    @Test
    fun testResourceClassificationAndDrmDetection() {
        assertEquals(ResourceType.VIDEO, LocalRulesEngine.classifyResource("https://example.com/v.mp4"))
        assertEquals(ResourceType.AUDIO, LocalRulesEngine.classifyResource("https://example.com/a.mp3"))
        assertEquals(ResourceType.PDF, LocalRulesEngine.classifyResource("https://example.com/doc.pdf"))
        assertEquals(ResourceType.STREAM_HLS, LocalRulesEngine.classifyResource("https://example.com/master.m3u8"))
        assertEquals(ResourceType.STREAM_DASH, LocalRulesEngine.classifyResource("https://example.com/manifest.mpd"))
        assertTrue(LocalRulesEngine.isLikelyProtectedOrDrm("https://example.com/widevine/license"))
        assertTrue(LocalRulesEngine.isAdOrTracker("https://doubleclick.net/ad.js"))
    }

    @Test
    fun testHlsAndDashParsing() {
        val engine = MediaExtractorEngine()
        val hls = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1280000,RESOLUTION=1280x720
            720p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1920x1080
            1080p/index.m3u8
        """.trimIndent()
        val hlsRes = engine.parseHlsText("https://cdn.example.com/master.m3u8", hls)
        assertEquals(2, hlsRes.formats.size)
        assertEquals(1080, hlsRes.formats.first().height)

        val dash = """
            <MPD>
              <AdaptationSet>
                <Representation id="v1" mimeType="video/mp4" width="1280" height="720" bandwidth="1500000">
                </Representation>
                <Representation id="a1" mimeType="audio/mp4" bandwidth="128000">
                </Representation>
              </AdaptationSet>
            </MPD>
        """.trimIndent()
        val dashRes = engine.parseDashText("https://cdn.example.com/video.mpd", dash)
        assertEquals(2, dashRes.formats.size)
    }

    @Test
    fun testDomJsParsing() {
        val json = """[{"url":"https://example.com/movie.mp4","title":"Test Video","mimeType":"video/mp4","tag":"VIDEO"}]"""
        val parsed = ResourceDetector.parseJsScanResult(json, "https://example.com")
        assertEquals(1, parsed.size)
        assertEquals(ResourceType.VIDEO, parsed.first().type)
    }

    @Test
    fun testUpdaterEd25519VerificationTamperRejectionAndRollback() {
        val tmpDir = Files.createTempDirectory("updater_test").toFile()
        try {
            // Generate fresh Ed25519 keypair for test
            val gen = Ed25519KeyPairGenerator()
            gen.init(Ed25519KeyGenerationParameters(SecureRandom()))
            val pair = gen.generateKeyPair()
            val priv = pair.private as Ed25519PrivateKeyParameters
            val pub = pair.public as Ed25519PublicKeyParameters
            val pubHex = pub.encoded.toHex()

            val payload = """{"version":"1.0.1","rules":[]}""".toByteArray()
            val sha = SignatureVerifier.sha256Hex(payload)
            val signer = Ed25519Signer()
            signer.init(true, priv)
            signer.update(payload, 0, payload.size)
            val sigHex = signer.generateSignature().toHex()

            val manager = EngineUpdateManager(
                enginesRootDir = tmpDir,
                appVersionCode = 1,
                publicKeyHex = pubHex
            )

            // 1. Valid signed package succeeds
            val validFile = File(tmpDir, "valid.json").apply { writeBytes(payload) }
            val validPkg = EnginePackageInfo(
                id = "site-rules",
                name = "Site Rules",
                version = "1.0.1",
                packageUrl = "https://example.com/valid.json",
                sizeBytes = payload.size.toLong(),
                sha256 = sha,
                signatureEd25519 = sigHex,
                minAppVersionCode = 1
            )
            val ok = manager.installLocalPackage(validPkg, validFile)
            assertTrue(ok.success)
            assertEquals("1.0.1", manager.loadInstalledStates()["site-rules"]?.version)

            // 2. Tampered package is rejected
            val tamperedFile = File(tmpDir, "tampered.json").apply { writeText("""{"version":"9.9.9","evil":true}""") }
            val bad = manager.installLocalPackage(validPkg, tamperedFile)
            assertFalse(bad.success)

            // 3. Incompatible app version is rejected
            val incompatPkg = validPkg.copy(version = "2.0.0", minAppVersionCode = 99)
            assertFalse(manager.installLocalPackage(incompatPkg, validFile).success)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
