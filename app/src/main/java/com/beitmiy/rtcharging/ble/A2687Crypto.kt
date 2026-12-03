package com.beitmiy.rtcharging.ble

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-GCM / P-256 layer of the A2687 session.
 *
 * Two key schedules: the firmware's static negotiation key (used until the
 * ECDH exchange completes) and the per-connection session key (bytes 0..16 of
 * the shared secret as the AES key, bytes 16..28 as the GCM nonce). The
 * protocol reuses one nonce per message and covers no AAD beyond a constant
 * block — weaknesses we tolerate to interoperate.
 *
 * Ported from charker/internal/a2687 (crypto.go).
 */
object A2687Crypto {
    private const val TAG_LENGTH = 16
    private val AAD = byteArrayOf(
        0x33.toByte(), 0x22.toByte(), 0x11.toByte(), 0x00.toByte(), 0x77.toByte(), 0x66.toByte(), 0x55.toByte(), 0x44.toByte(),
        0xBB.toByte(), 0xAA.toByte(), 0x99.toByte(), 0x88.toByte(), 0xFF.toByte(), 0xEE.toByte(), 0xDD.toByte(), 0xCC.toByte(),
    )
    private val NEGOTIATION_KEY = byteArrayOf(
        0xB8.toByte(), 0xFF.toByte(), 0x74.toByte(), 0x22.toByte(), 0x95.toByte(), 0x5D.toByte(), 0x4E.toByte(), 0xB6.toByte(),
        0xD5.toByte(), 0x54.toByte(), 0xA2.toByte(), 0xC4.toByte(), 0x70.toByte(), 0x28.toByte(), 0x05.toByte(), 0x59.toByte(),
    )
    private val NEGOTIATION_NONCE = byteArrayOf(
        0x6B.toByte(), 0xA3.toByte(), 0xE3.toByte(), 0xF2.toByte(), 0xF3.toByte(), 0xA6.toByte(), 0x0F.toByte(), 0x29.toByte(), 0x71.toByte(), 0xCE.toByte(), 0x5D.toByte(), 0x1F.toByte(),
    )

    data class Keys(val key: ByteArray, val nonce: ByteArray)

    fun negotiationKeys(): Keys = Keys(NEGOTIATION_KEY.copyOf(), NEGOTIATION_NONCE.copyOf())

    fun keysFromSecret(secret: ByteArray): Keys {
        require(secret.size >= 28) { "shared secret too short (${secret.size} bytes, need 28)" }
        return Keys(secret.copyOfRange(0, 16), secret.copyOfRange(16, 28))
    }

    /** AES-GCM seal: ciphertext||tag. */
    fun seal(plaintext: ByteArray, keys: Keys): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(keys.key, "AES"),
            GCMParameterSpec(TAG_LENGTH * 8, keys.nonce),
        )
        cipher.updateAAD(AAD)
        return cipher.doFinal(plaintext)
    }

    /** AES-GCM open; fail-closed on any tag mismatch. */
    fun open(payload: ByteArray, keys: Keys): ByteArray? {
        if (payload.size <= TAG_LENGTH) return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(keys.key, "AES"),
                GCMParameterSpec(TAG_LENGTH * 8, keys.nonce),
            )
            cipher.updateAAD(AAD)
            cipher.doFinal(payload)
        } catch (e: Exception) {
            null
        }
    }

    /** A fresh P-256 ephemeral key pair for one connection. */
    fun generateEphemeralKeyPair(): KeyPair {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"))
        return gen.generateKeyPair()
    }

    /** The raw uncompressed X||Y point (64 bytes, no 0x04 prefix). */
    fun rawPublicKey(publicKey: PublicKey): ByteArray {
        // Parse the X.509 encoded EC public key to extract the EC point.
        // The point (0x04 || X || Y) is in the BIT STRING near the end.
        val encoded = publicKey.encoded ?: return ByteArray(64)
        var i = 0
        while (i < encoded.size - 66) {
            if (encoded[i] == 0x04.toByte() && i + 65 < encoded.size) {
                return encoded.copyOfRange(i + 1, i + 65)
            }
            i++
        }
        return ByteArray(64)
    }

    /**
     * Derives the 32-byte P-256 shared secret from the device's raw 64-byte
     * point; returns null when the point is invalid.
     */
    fun sharedSecret(privateKey: PrivateKey, devicePoint: ByteArray): ByteArray? {
        if (devicePoint.size != 64) return null
        try {
            val factory = KeyFactory.getInstance("EC")
            val params = factory.getKeySpec(privateKey, ECPrivateKeySpec::class.java).params
            val x = BigInteger(1, devicePoint.copyOfRange(0, 32))
            val y = BigInteger(1, devicePoint.copyOfRange(32, 64))
            val publicKey = factory.generatePublic(ECPublicKeySpec(ECPoint(x, y), params))
            val agreement = KeyAgreement.getInstance("ECDH")
            agreement.init(privateKey)
            agreement.doPhase(publicKey, true)
            return agreement.generateSecret()
        } catch (e: Exception) {
            return null
        }
    }

    private fun leftPad(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        // Strip the sign byte when present.
        val body = if (bytes.size == 33 && bytes[0] == 0.toByte()) bytes.copyOfRange(1, 33) else bytes
        return if (body.size == 32) body else ByteArray(32 - body.size) + body
    }

    private fun concat(a: ByteArray, b: ByteArray): ByteArray {
        val out = ByteArray(a.size + b.size)
        System.arraycopy(a, 0, out, 0, a.size)
        System.arraycopy(b, 0, out, a.size, b.size)
        return out
    }
}
