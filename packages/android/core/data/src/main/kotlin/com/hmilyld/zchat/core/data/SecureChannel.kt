package com.hmilyld.zchat.core.data

import com.hmilyld.zchat.core.crypto.Handshake
import com.hmilyld.zchat.core.crypto.MessageOpener
import com.hmilyld.zchat.core.crypto.MessageSealer
import com.hmilyld.zchat.core.crypto.Payload
import com.hmilyld.zchat.core.crypto.Seat
import com.hmilyld.zchat.core.crypto.SessionKeys
import com.hmilyld.zchat.core.crypto.X25519
import com.hmilyld.zchat.core.crypto.X25519KeyPair
import com.hmilyld.zchat.core.crypto.Zc1
import com.hmilyld.zchat.core.network.Frame
import com.hmilyld.zchat.core.network.FrameType
import com.hmilyld.zchat.core.network.MessagePayload

class HandshakeFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 一次房间内的加密会话（`docs/PROTOCOL.md` §3–§4）。
 *
 * - 只管密钥、序号与消息封装，不碰网络：出站帧通过 [send] 交回调用方；
 * - 每次连接、每次重连都是新的临时密钥对，旧密钥不保留；
 * - 握手任何一步失败都抛 [HandshakeFailure]，由 repository 转成"断开"。
 */
class SecureChannel(
    private val seat: Seat,
    private val roomId: ByteArray,
    private val send: (Frame) -> Unit,
) {

    var sas: String? = null
        private set

    var isReady: Boolean = false
        private set

    private var keyPair: X25519KeyPair? = null
    private var keys: SessionKeys? = null
    private var transcript: ByteArray? = null
    private var sealer: MessageSealer? = null
    private var opener: MessageOpener? = null

    /** A 侧发起。B 侧不得调用。 */
    fun start() {
        check(seat == Seat.A) { "only seat A initiates the handshake" }
        check(!isReady) { "handshake already completed" }
        val pair = X25519.generateKeyPair()
        keyPair = pair
        send(Frame(FrameType.KEY_INIT, pair.publicKey))
    }

    fun onFrame(frame: Frame) {
        when (frame.type) {
            FrameType.KEY_INIT -> {
                if (seat == Seat.B) onKeyInit(frame.payload)
            }
            FrameType.KEY_RESP -> {
                if (seat == Seat.A) onKeyResp(frame.payload)
            }
            FrameType.KEY_CONFIRM -> {
                if (seat == Seat.B) onKeyConfirm(frame.payload)
            }
            FrameType.KEY_CONFIRMED -> {
                if (seat == Seat.A) onKeyConfirmed(frame.payload)
            }
            else -> Unit
        }
    }

    fun sealText(text: String): Frame {
        val sealer = sealer ?: throw HandshakeFailure("channel not ready")
        val sealed = sealer.seal(Zc1.TYPE_TEXT, Payload.encodeText(text))
        return Frame(FrameType.TEXT, MessagePayload.encode(sealed.seq, sealed.ciphertext))
    }

    fun openText(payload: ByteArray): String {
        val opener = opener ?: throw HandshakeFailure("channel not ready")
        val plaintext = opener.open(Zc1.TYPE_TEXT, MessagePayload.seqOf(payload), MessagePayload.ciphertextOf(payload))
        return Payload.decodeText(plaintext)
    }

    fun sealImage(mime: String, width: Int, height: Int, bytes: ByteArray): Frame {
        val sealer = sealer ?: throw HandshakeFailure("channel not ready")
        val sealed = sealer.seal(Zc1.TYPE_IMAGE, Payload.encodeImage(mime, width, height, bytes))
        return Frame(FrameType.IMAGE, MessagePayload.encode(sealed.seq, sealed.ciphertext))
    }

    fun openImage(payload: ByteArray): Payload.Decoded.Image {
        val opener = opener ?: throw HandshakeFailure("channel not ready")
        val plaintext = opener.open(
            Zc1.TYPE_IMAGE,
            MessagePayload.seqOf(payload),
            MessagePayload.ciphertextOf(payload),
        )
        return Payload.decodeImage(plaintext)
    }

    fun sealFile(name: String, mime: String, bytes: ByteArray): Frame {
        val sealer = sealer ?: throw HandshakeFailure("channel not ready")
        val sealed = sealer.seal(Zc1.TYPE_FILE, Payload.encodeFile(name, mime, bytes))
        return Frame(FrameType.FILE, MessagePayload.encode(sealed.seq, sealed.ciphertext))
    }

    fun openFile(payload: ByteArray): Payload.Decoded.File {
        val opener = opener ?: throw HandshakeFailure("channel not ready")
        val plaintext = opener.open(
            Zc1.TYPE_FILE,
            MessagePayload.seqOf(payload),
            MessagePayload.ciphertextOf(payload),
        )
        return Payload.decodeFile(plaintext)
    }

    fun destroy() {
        keys?.destroy()
        sealer?.destroy()
        opener?.destroy()
        keyPair?.destroy()
        keys = null
        sealer = null
        opener = null
        keyPair = null
        transcript = null
        isReady = false
        sas = null
    }

    private fun onKeyInit(peerPublicKey: ByteArray) {
        if (peerPublicKey.size != X25519.KEY_SIZE) throw HandshakeFailure("bad KEY_INIT length")

        val pair = X25519.generateKeyPair()
        keyPair = pair
        val shared = X25519.sharedSecret(pair.privateKey, peerPublicKey)
        val derived = Handshake.derive(shared, roomId, peerPublicKey, pair.publicKey)
        keys = derived
        transcript = Handshake.transcript(roomId, peerPublicKey, pair.publicKey)
        send(Frame(FrameType.KEY_RESP, pair.publicKey))
    }

    private fun onKeyResp(peerPublicKey: ByteArray) {
        if (peerPublicKey.size != X25519.KEY_SIZE) throw HandshakeFailure("bad KEY_RESP length")
        val pair = keyPair ?: throw HandshakeFailure("KEY_RESP without KEY_INIT")

        val shared = X25519.sharedSecret(pair.privateKey, peerPublicKey)
        val derived = Handshake.derive(shared, roomId, pair.publicKey, peerPublicKey)
        keys = derived
        val t = Handshake.transcript(roomId, pair.publicKey, peerPublicKey)
        transcript = t
        send(Frame(FrameType.KEY_CONFIRM, derived.confirmationTag(Seat.A, t)))
    }

    private fun onKeyConfirm(tag: ByteArray) {
        val derived = keys ?: throw HandshakeFailure("KEY_CONFIRM without KEY_RESP")
        val t = transcript ?: throw HandshakeFailure("missing transcript")
        if (!derived.verifyConfirmation(Seat.A, t, tag)) {
            throw HandshakeFailure("peer failed key confirmation")
        }
        send(Frame(FrameType.KEY_CONFIRMED, derived.confirmationTag(Seat.B, t)))
        becomeReady()
    }

    private fun onKeyConfirmed(tag: ByteArray) {
        val derived = keys ?: throw HandshakeFailure("KEY_CONFIRMED without KEY_RESP")
        val t = transcript ?: throw HandshakeFailure("missing transcript")
        if (!derived.verifyConfirmation(Seat.B, t, tag)) {
            throw HandshakeFailure("peer failed key confirmation")
        }
        becomeReady()
    }

    private fun becomeReady() {
        val derived = keys ?: throw HandshakeFailure("no keys")
        sealer = MessageSealer(derived.sendKey(seat))
        opener = MessageOpener(derived.receiveKey(seat))
        sas = derived.sas
        isReady = true
    }
}
