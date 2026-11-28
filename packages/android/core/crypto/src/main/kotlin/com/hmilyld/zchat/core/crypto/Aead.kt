package com.hmilyld.zchat.core.crypto

import java.nio.charset.StandardCharsets
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** AEAD 校验失败（密钥不对、密文被改、AAD 不匹配）。 */
class DecryptException(message: String, cause: Throwable? = null) : CryptoException(message, cause)

/** 序号不连续：可能是丢帧，也可能是重放。协议要求直接断开。 */
class SequenceException(message: String) : CryptoException(message)

class SealedMessage(val seq: Long, val ciphertext: ByteArray)

/**
 * 单向 AEAD 封装。nonce 由计数器派生，绝不复用；seq 与类型都进 AAD，
 * 因此改任何一个字节都会导致解密失败。
 */
class MessageSealer(key: ByteArray, startSeq: Long = 0L) {

    private val keySpec: SecretKeySpec
    private var nextSeq = startSeq

    init {
        require(key.size == Zc1.AES_KEY_LEN) { "AES key must be 32 bytes" }
        keySpec = SecretKeySpec(key.copyOf(), "AES")
    }

    @Synchronized
    fun seal(type: Byte, plaintext: ByteArray): SealedMessage {
        check(nextSeq <= MAX_SEQ) { "sequence exhausted, re-handshake required" }
        val seq = nextSeq
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(128, Aead.nonce(seq)))
        cipher.updateAAD(Aead.aad(type, seq))
        val ciphertext = cipher.doFinal(plaintext)
        nextSeq++
        return SealedMessage(seq, ciphertext)
    }

    fun destroy() {
        val raw = keySpec.encoded
        if (raw != null) Bytes.wipe(raw)
    }
}

class MessageOpener(key: ByteArray, startSeq: Long = 0L) {

    private val keySpec: SecretKeySpec
    private var expectedSeq = startSeq

    init {
        require(key.size == Zc1.AES_KEY_LEN) { "AES key must be 32 bytes" }
        keySpec = SecretKeySpec(key.copyOf(), "AES")
    }

    @Synchronized
    fun open(type: Byte, seq: Long, ciphertext: ByteArray): ByteArray {
        if (seq != expectedSeq) {
            throw SequenceException("expected seq $expectedSeq but got $seq")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, Aead.nonce(seq)))
        cipher.updateAAD(Aead.aad(type, seq))
        val plaintext = try {
            cipher.doFinal(ciphertext)
        } catch (e: javax.crypto.AEADBadTagException) {
            throw DecryptException("aead tag mismatch", e)
        } catch (e: java.security.GeneralSecurityException) {
            throw DecryptException("aead failure", e)
        }
        expectedSeq++
        return plaintext
    }

    @Synchronized
    fun reset(expectedSeq: Long) {
        this.expectedSeq = expectedSeq
    }

    fun destroy() {
        val raw = keySpec.encoded
        if (raw != null) Bytes.wipe(raw)
    }
}

internal object Aead {

    fun nonce(seq: Long): ByteArray = Bytes.concat(ByteArray(4), Bytes.longToBytes(seq))

    fun aad(type: Byte, seq: Long): ByteArray = Bytes.concat(
        Zc1.HANDSHAKE_LABEL.toByteArray(StandardCharsets.UTF_8),
        byteArrayOf(type),
        Bytes.longToBytes(seq),
    )
}

private const val TRANSFORMATION = "AES/GCM/NoPadding"

private const val MAX_SEQ = 0xFFFF_FFFFL
