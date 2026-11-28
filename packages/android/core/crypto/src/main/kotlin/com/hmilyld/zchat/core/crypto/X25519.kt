package com.hmilyld.zchat.core.crypto

import org.bouncycastle.math.ec.rfc7748.X25519 as BcX25519
import java.security.SecureRandom

open class CryptoException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** 对端公钥是低阶点（协商结果全零）时抛出。 */
class InvalidPeerKeyException : CryptoException("invalid peer public key")

/** X25519 临时密钥对。私钥只在内存中存活，进程结束即消失。 */
class X25519KeyPair(
    val privateKey: ByteArray,
    val publicKey: ByteArray,
) {
    fun destroy() = Bytes.wipe(privateKey)
}

/**
 * RFC 7748 X25519。非对称加密原语由 BouncyCastle 提供，本类只负责
 * 长度校验、clamping 与"全零结果即拒绝"这条协议要求。
 */
object X25519 {

    const val KEY_SIZE = 32

    private val random = SecureRandom()

    fun generateKeyPair(): X25519KeyPair {
        val privateKey = ByteArray(KEY_SIZE)
        BcX25519.generatePrivateKey(random, privateKey)
        return X25519KeyPair(privateKey, publicKeyFrom(privateKey))
    }

    fun publicKeyFrom(privateKey: ByteArray): ByteArray {
        require(privateKey.size == KEY_SIZE) { "private key must be $KEY_SIZE bytes" }
        val clamped = privateKey.copyOf()
        // RFC 7748 要求标量先 clamp；BC 的底层实现不做这件事。
        BcX25519.clampPrivateKey(clamped)
        val publicKey = ByteArray(KEY_SIZE)
        BcX25519.generatePublicKey(clamped, 0, publicKey, 0)
        Bytes.wipe(clamped)
        return publicKey
    }

    fun sharedSecret(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray {
        require(privateKey.size == KEY_SIZE) { "private key must be $KEY_SIZE bytes" }
        require(peerPublicKey.size == KEY_SIZE) { "peer public key must be $KEY_SIZE bytes" }
        val clamped = privateKey.copyOf()
        BcX25519.clampPrivateKey(clamped)
        val shared = ByteArray(KEY_SIZE)
        val ok = BcX25519.calculateAgreement(clamped, 0, peerPublicKey, 0, shared, 0)
        Bytes.wipe(clamped)
        if (!ok) {
            Bytes.wipe(shared)
            throw InvalidPeerKeyException()
        }
        return shared
    }
}
