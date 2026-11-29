package com.hmilyld.zchat.core.crypto

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 与 `docs/vectors/zc1.json`（由 `docs/vectors/generate.mjs` 用 Node 的 OpenSSL
 * 绑定独立算出）逐项比对。这是 Kotlin 实现"没有写错"的唯一硬证据。
 */
class Zc1VectorsTest {

    private val vectors: JsonObject = load()

    private val privA get() = hex("keyPairs", 0, "privateKey")
    private val pubA get() = hex("keyPairs", 0, "publicKey")
    private val privB get() = hex("keyPairs", 1, "privateKey")
    private val pubB get() = hex("keyPairs", 1, "publicKey")
    private val roomId get() = hex("roomId")

    private val keys: SessionKeys by lazy {
        Handshake.derive(
            sharedSecret = X25519.sharedSecret(privA, pubB),
            roomId = roomId,
            publicKeyA = pubA,
            publicKeyB = pubB,
        )
    }

    @Test
    fun `public keys derive from private keys`() {
        assertArrayEquals(pubA, X25519.publicKeyFrom(privA))
        assertArrayEquals(pubB, X25519.publicKeyFrom(privB))
    }

    @Test
    fun `shared secret is symmetric and matches reference`() {
        val ab = X25519.sharedSecret(privA, pubB)
        val ba = X25519.sharedSecret(privB, pubA)
        assertArrayEquals(hex("sharedSecret"), ab)
        assertArrayEquals(ab, ba)
    }

    @Test
    fun `transcript binds room id and both public keys`() {
        val expected = hex("transcript")
        assertArrayEquals(expected, Handshake.transcript(roomId, pubA, pubB))
        // 顺序敏感：交换公钥必须得到不同的转录
        assertTrue(!expected.contentEquals(Handshake.transcript(roomId, pubB, pubA)))
    }

    @Test
    fun `derived keys match reference`() {
        assertArrayEquals(hex("kA2B"), keys.keyA2B)
        assertArrayEquals(hex("kB2A"), keys.keyB2A)
        assertArrayEquals(hex("confirmKeyA"), keys.confirmKeyA)
        assertArrayEquals(hex("confirmKeyB"), keys.confirmKeyB)
        assertEquals(vectors["sasValue"]!!.jsonPrimitive.int, keys.sasValue)
        assertEquals(vectors["sas"]!!.jsonPrimitive.content, keys.sas)
    }

    @Test
    fun `confirmation tags match reference`() {
        val transcript = Handshake.transcript(roomId, pubA, pubB)
        assertArrayEquals(hex("confirmA"), keys.confirmationTag(Seat.A, transcript))
        assertArrayEquals(hex("confirmB"), keys.confirmationTag(Seat.B, transcript))
        assertTrue(keys.verifyConfirmation(Seat.A, transcript, hex("confirmA")))
        assertTrue(!keys.verifyConfirmation(Seat.A, transcript, hex("confirmB")))
    }

    @Test
    fun `direction keys are bound to seats`() {
        assertArrayEquals(keys.keyA2B, keys.sendKey(Seat.A))
        assertArrayEquals(keys.keyA2B, keys.receiveKey(Seat.B))
        assertArrayEquals(keys.keyB2A, keys.sendKey(Seat.B))
        assertArrayEquals(keys.keyB2A, keys.receiveKey(Seat.A))
    }

    @Test
    fun `text message matches reference and round trips`() {
        val textVector = vectors["text"]!!.jsonObject
        val plaintext = textVector["plaintext"]!!.jsonPrimitive.content
        val expectedCiphertext = Bytes.fromHex(textVector["ciphertext"]!!.jsonPrimitive.content)

        val sealer = MessageSealer(keys.sendKey(Seat.A))
        val sealed = sealer.seal(Zc1.TYPE_TEXT, Payload.encodeText(plaintext))

        assertEquals(textVector["seq"]!!.jsonPrimitive.long, sealed.seq)
        assertArrayEquals(expectedCiphertext, sealed.ciphertext)

        val opener = MessageOpener(keys.receiveKey(Seat.B))
        val opened = opener.open(Zc1.TYPE_TEXT, sealed.seq, sealed.ciphertext)
        assertEquals(plaintext, Payload.decodeText(opened))
    }

    @Test
    fun `image message matches reference and keeps its header`() {
        val imageVector = vectors["image"]!!.jsonObject
        val mime = imageVector["mime"]!!.jsonPrimitive.content
        val width = imageVector["width"]!!.jsonPrimitive.int
        val height = imageVector["height"]!!.jsonPrimitive.int
        val bytes = Bytes.fromHex(imageVector["bytes"]!!.jsonPrimitive.content)
        val seq = imageVector["seq"]!!.jsonPrimitive.long
        val expectedCiphertext = Bytes.fromHex(imageVector["ciphertext"]!!.jsonPrimitive.content)

        val sealer = MessageSealer(keys.sendKey(Seat.A), startSeq = seq)
        val sealed = sealer.seal(Zc1.TYPE_IMAGE, Payload.encodeImage(mime, width, height, bytes))
        assertArrayEquals(expectedCiphertext, sealed.ciphertext)

        val opened = MessageOpener(keys.receiveKey(Seat.B), startSeq = seq)
            .open(Zc1.TYPE_IMAGE, sealed.seq, sealed.ciphertext)
        val decoded = Payload.decodeImage(opened)
        assertEquals(mime, decoded.mime)
        assertEquals(width, decoded.width)
        assertEquals(height, decoded.height)
        assertArrayEquals(bytes, decoded.bytes)
    }

    @Test(expected = SequenceException::class)
    fun `out of order sequence is rejected`() {
        MessageOpener(keys.receiveKey(Seat.B)).open(
            Zc1.TYPE_TEXT,
            seq = 1,
            ciphertext = ByteArray(Zc1.GCM_TAG_LEN),
        )
    }

    @Test(expected = DecryptException::class)
    fun `tampered ciphertext is rejected`() {
        val sealer = MessageSealer(keys.sendKey(Seat.A))
        val sealed = sealer.seal(Zc1.TYPE_TEXT, Payload.encodeText("tamper me"))
        sealed.ciphertext[0] = (sealed.ciphertext[0].toInt() xor 0x01).toByte()
        MessageOpener(keys.receiveKey(Seat.B)).open(Zc1.TYPE_TEXT, sealed.seq, sealed.ciphertext)
    }

    @Test(expected = DecryptException::class)
    fun `wrong content type is rejected because it is part of the aad`() {
        val sealer = MessageSealer(keys.sendKey(Seat.A))
        val sealed = sealer.seal(Zc1.TYPE_TEXT, Payload.encodeText("aad"))
        MessageOpener(keys.receiveKey(Seat.B)).open(Zc1.TYPE_IMAGE, sealed.seq, sealed.ciphertext)
    }

    @Test(expected = InvalidPeerKeyException::class)
    fun `low order peer key is rejected`() {
        X25519.sharedSecret(privA, ByteArray(X25519.KEY_SIZE))
    }

    private fun hex(key: String): ByteArray = Bytes.fromHex(vectors[key]!!.jsonPrimitive.content)

    private fun hex(key: String, index: Int, field: String): ByteArray {
        val item = vectors[key]!!.jsonArray[index].jsonObject
        return Bytes.fromHex(item[field]!!.jsonPrimitive.content)
    }

    private fun load(): JsonObject {
        val stream = javaClass.getResourceAsStream("/zc1.json")
            ?: error("zc1.json missing from test resources; run: node docs/vectors/generate.mjs")
        val text = stream.use { it.readBytes().decodeToString() }
        return Json.parseToJsonElement(text).jsonObject
    }
}
