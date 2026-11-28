package com.hmilyld.zchat.core.crypto

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class Seat { A, B }

/**
 * 握手产物。方向密钥按 seat 绑定：A 发送用 `kA2B`，B 发送用 `kB2A`，
 * 这样两个方向永不共用 nonce 空间。
 */
class SessionKeys internal constructor(
    internal val keyA2B: ByteArray,
    internal val keyB2A: ByteArray,
    internal val confirmKeyA: ByteArray,
    internal val confirmKeyB: ByteArray,
    val sasValue: Int,
) {

    /** 6 位安全码，供两人口头核对。 */
    val sas: String = Zc1.formatSas(sasValue)

    fun sendKey(seat: Seat): ByteArray = (if (seat == Seat.A) keyA2B else keyB2A).copyOf()

    fun receiveKey(seat: Seat): ByteArray = (if (seat == Seat.A) keyB2A else keyA2B).copyOf()

    /** A 校 B 的 tag、B 校 A 的 tag，因此 seat 决定用哪个 confirm key。 */
    internal fun confirmationTag(seat: Seat, transcript: ByteArray): ByteArray {
        val key = if (seat == Seat.A) confirmKeyA else confirmKeyB
        val label = if (seat == Seat.A) Zc1.CONFIRM_LABEL_A else Zc1.CONFIRM_LABEL_B
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        mac.update(label.toByteArray(StandardCharsets.UTF_8))
        mac.update(transcript)
        return mac.doFinal()
    }

    fun verifyConfirmation(seat: Seat, transcript: ByteArray, tag: ByteArray): Boolean =
        Bytes.constantTimeEquals(confirmationTag(seat, transcript), tag)

    fun destroy() = Bytes.wipe(keyA2B, keyB2A, confirmKeyA, confirmKeyB)
}

/**
 * ZC/1 握手派生（`docs/PROTOCOL.md` §3.2）。
 *
 * 刻意把 transcript 绑定进 salt：roomId 与双方公钥任何一项不同，派生出的
 * 密钥就完全不同，注册表式的重放无法复用。
 */
object Handshake {

    fun transcript(roomId: ByteArray, publicKeyA: ByteArray, publicKeyB: ByteArray): ByteArray {
        require(roomId.size == 16) { "roomId must be 16 bytes" }
        require(publicKeyA.size == X25519.KEY_SIZE) { "publicKeyA must be 32 bytes" }
        require(publicKeyB.size == X25519.KEY_SIZE) { "publicKeyB must be 32 bytes" }
        return Bytes.concat(
            Zc1.HANDSHAKE_LABEL.toByteArray(StandardCharsets.UTF_8),
            byteArrayOf(0),
            roomId,
            publicKeyA,
            publicKeyB,
        )
    }

    fun derive(
        sharedSecret: ByteArray,
        roomId: ByteArray,
        publicKeyA: ByteArray,
        publicKeyB: ByteArray,
    ): SessionKeys {
        require(sharedSecret.size == X25519.KEY_SIZE) { "shared secret must be 32 bytes" }
        val transcript = transcript(roomId, publicKeyA, publicKeyB)
        val salt = MessageDigest.getInstance("SHA-256").digest(transcript)
        val prk = Hkdf.extract(salt, sharedSecret)

        fun expand(label: String, length: Int): ByteArray =
            Hkdf.expand(prk, label.toByteArray(StandardCharsets.UTF_8), length)

        val keyA2B = expand(Zc1.INFO_KEY_A2B, Zc1.AES_KEY_LEN)
        val keyB2A = expand(Zc1.INFO_KEY_B2A, Zc1.AES_KEY_LEN)
        val confirmA = expand(Zc1.INFO_CONFIRM_A, 32)
        val confirmB = expand(Zc1.INFO_CONFIRM_B, 32)
        val sasBytes = expand(Zc1.INFO_SAS, 8)
        val sasValue = (Bytes.u32ToLong(sasBytes) % Zc1.SAS_MODULUS).toInt()

        Bytes.wipe(salt, prk, sasBytes)
        return SessionKeys(keyA2B, keyB2A, confirmA, confirmB, sasValue)
    }
}
