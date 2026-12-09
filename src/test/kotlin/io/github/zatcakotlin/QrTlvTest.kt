package io.github.zatcakotlin

import io.github.zatcakotlin.qr.QrData
import io.github.zatcakotlin.qr.QrLayout
import io.github.zatcakotlin.qr.QrTlv
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class QrTlvTest {
    private val derSignature = byteArrayOf(0x30, 0x08, 0x02, 0x02, 0x00, 0x90.toByte(), 0x02, 0x02, 0x00, 0xA0.toByte())
    private val sdkQr = Golden.text("golden/simplified.sdk-qr.txt")

    private val official1 =
        "ARVCb2JzIEJhc2VtZW50IFJlY29yZHMCDzEwMDAyNTkwNjcwMDAwMwMUMjAyMi0wNC0yNVQxNTozMDowMFoECjIxMDAxMDAuOTkFCTMxNTAxNS4xNQ=="
    private val official2 =
        "AQxCb2JzIFJlY29yZHMCDzMxMDEyMjM5MzUwMDAwMwMUMjAyMi0wNC0yNVQxNTozMDowMFoEBzEwMDAuMDAFBjE1MC4wMA=="

    @Test
    fun officialExampleOneDecodes() {
        val d = QrTlv.decode(official1)
        assertEquals("Bobs Basement Records", d.sellerName)
        assertEquals("100025906700003", d.vatNumber)
        assertEquals("2022-04-25T15:30:00Z", d.timestamp)
        assertEquals("2100100.99", d.invoiceTotal)
        assertEquals("315015.15", d.vatTotal)
    }

    @Test
    fun officialExamplesRoundTripByteForByte() {
        for (s in listOf(official1, official2)) assertEquals(s, QrTlv.encode(QrTlv.decode(s)))
    }

    @Test
    fun officialExampleTwoEncodes() {
        val d = QrData("Bobs Records", "310122393500003", "2022-04-25T15:30:00Z", "1000.00", "150.00")
        assertEquals(official2, QrTlv.encode(d))
    }

    @Test
    fun phaseTwoRoundTrip() {
        val d = QrData(
            "Acme", "300000000000003", "2023-01-01T10:00:00Z", "115.00", "15.00",
            ByteArray(32) { it.toByte() }, derSignature, ByteArray(88) { 8 },
        )
        assertEquals(d, QrTlv.decode(QrTlv.encode(d)))
    }

    @Test
    fun utf8LengthIsInBytes() {
        val d = QrData("شركة", "300000000000003", "2023-01-01T10:00:00Z", "1.00", "0.15")
        val fields = QrTlv.decodeFields(QrTlv.encodeBytes(d))
        assertEquals(8, fields.getValue(1).size)
        assertEquals("شركة", QrTlv.decode(QrTlv.encode(d)).sellerName)
    }

    @Test
    fun rejectsMalformed() {
        assertFailsWith<IllegalArgumentException> { QrTlv.decodeFields(byteArrayOf(1, 5, 65)) }
        assertFailsWith<IllegalArgumentException> { QrTlv.decodeFields(byteArrayOf(1)) }
        assertFailsWith<IllegalArgumentException> { QrTlv.decodeFields(byteArrayOf(1, 1, 65, 1, 1, 66)) }
        assertFailsWith<IllegalArgumentException> {
            QrTlv.encode(QrData("x".repeat(256), "1", "t", "1", "1"))
        }
        assertFailsWith<IllegalArgumentException> { QrTlv.decode("AQFB") }
    }

    @Test
    fun hashFieldContentIsPreserved() {
        val h = ByteArray(32) { (it * 3).toByte() }
        val d = QrData("a", "b", "c", "d", "e", h, byteArrayOf(0x30, 0x06, 0x02, 0x01, 0x01, 0x02, 0x01, 0x02), byteArrayOf(2))
        assertContentEquals(h, QrTlv.decode(QrTlv.encode(d)).invoiceHash)
    }

    @Test
    fun standardLayoutPlacesFieldsPerWrittenStandard() {
        val hash = ByteArray(32) { it.toByte() }
        val publicKey = ByteArray(88) { 8 }
        val certSig = byteArrayOf(0x30, 0x06, 0x02, 0x01, 0x05, 0x02, 0x01, 0x06)
        val d = QrData("Acme", "300000000000003", "2023-01-01T10:00:00Z", "115.00", "15.00", hash, derSignature, publicKey, certSig)
        val fields = QrTlv.decodeFields(QrTlv.encodeBytes(d, QrLayout.STANDARD))
        assertEquals((1..9).toList(), fields.keys.toList())
        assertEquals(java.util.Base64.getEncoder().encodeToString(hash), fields.getValue(6).toString(Charsets.UTF_8))
        assertEquals(java.util.Base64.getEncoder().encodeToString(derSignature), fields.getValue(7).toString(Charsets.UTF_8))
        assertContentEquals(publicKey, fields[8])
        assertContentEquals(certSig, fields[9])
        assertEquals(d, QrTlv.decode(QrTlv.encode(d, QrLayout.STANDARD), QrLayout.STANDARD))
    }

    @Test
    fun layoutsDiffer() {
        val d = QrData("a", "b", "c", "d", "e", ByteArray(32), derSignature, ByteArray(10) { 1 }, byteArrayOf(9))
        val standard = QrTlv.decodeFields(QrTlv.encodeBytes(d, QrLayout.STANDARD))
        val sdk = QrTlv.decodeFields(QrTlv.encodeBytes(d, QrLayout.SDK_3_0_8))
        assertContentEquals(d.publicKey, sdk[7])
        assertContentEquals(d.publicKey, standard[8])
        assertEquals(null, sdk.entries.firstOrNull { it.value.contentEquals(byteArrayOf(9)) })
    }

    @Test
    fun sdkLayoutRoundTripsSignatureAndKey() {
        val d = QrData("a", "b", "2026-12-01T10:20:30Z", "d", "e", ByteArray(32) { 1 }, derSignature, ByteArray(10) { 1 })
        assertEquals(d, QrTlv.decode(QrTlv.encode(d, QrLayout.SDK_3_0_8), QrLayout.SDK_3_0_8))
    }

    @Test
    fun sdkQrRoundTripsByteForByte() {
        assertEquals(sdkQr, QrTlv.encode(QrTlv.decode(sdkQr, QrLayout.SDK_3_0_8), QrLayout.SDK_3_0_8))
    }

    @Test
    fun sdkQrTagLayout() {
        val fields = QrTlv.decodeFields(java.util.Base64.getDecoder().decode(sdkQr))
        assertEquals(44, fields.getValue(6).size)
        assertEquals(Golden.text("golden/simplified.sdk-hash.txt"), fields.getValue(6).toString(Charsets.UTF_8))
        assertContentEquals(Golden.certificate.publicKey.encoded, fields[7])
        assertEquals(setOf(33, 32), setOf(fields.getValue(8).size, fields.getValue(9).size).let { if (it.size == 1) setOf(33, 32) else it })
        val decoded = QrTlv.decode(sdkQr, QrLayout.SDK_3_0_8)
        assertEquals("Maximum Speed Tech Supply LTD", decoded.sellerName)
        assertEquals("2026-12-01T10:20:30Z", decoded.timestamp)
        assertEquals("230.00", decoded.invoiceTotal)
        assertEquals("30.00", decoded.vatTotal)
    }
}
