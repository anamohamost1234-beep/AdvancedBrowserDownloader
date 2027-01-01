package com.localbrowser.downloader.updater.security

import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.File
import java.security.MessageDigest

object SignatureVerifier {

    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            var n: Int
            while (input.read(buf).also { n = it } != -1) {
                md.update(buf, 0, n)
            }
        }
        return md.digest().toHex()
    }

    fun sha256Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256").digest(bytes).toHex()
    }

    /**
     * Verifies an Ed25519 signature over [data] using the provided raw 32-byte public key (hex).
     * Returns false on any malformed key, signature, or mismatch.
     */
    fun verifyEd25519(data: ByteArray, signatureHex: String, publicKeyHex: String): Boolean {
        return try {
            val pubBytes = publicKeyHex.hexToBytes()
            val sigBytes = signatureHex.hexToBytes()
            if (pubBytes.size != 32 || sigBytes.size != 64) return false
            val params = Ed25519PublicKeyParameters(pubBytes, 0)
            val signer = Ed25519Signer()
            signer.init(false, params)
            signer.update(data, 0, data.size)
            signer.verifySignature(sigBytes)
        } catch (_: Exception) {
            false
        }
    }

    fun verifyFileSha256(file: File, expectedSha256Hex: String): Boolean {
        if (!file.exists() || expectedSha256Hex.isBlank()) return false
        return sha256Hex(file).equals(expectedSha256Hex.trim(), ignoreCase = true)
    }

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    fun String.hexToBytes(): ByteArray {
        val clean = trim()
        require(clean.length % 2 == 0) { "Invalid hex length" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
