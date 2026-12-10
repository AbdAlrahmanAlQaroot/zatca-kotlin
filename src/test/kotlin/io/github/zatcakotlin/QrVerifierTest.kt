package io.github.zatcakotlin

import io.github.zatcakotlin.Golden.CAC
import io.github.zatcakotlin.Golden.CBC
import io.github.zatcakotlin.qr.QrLayout
import io.github.zatcakotlin.qr.QrTlv
import io.github.zatcakotlin.qr.QrVerifier
import io.github.zatcakotlin.sign.InvoiceSigner
import io.github.zatcakotlin.sign.Secp256k1
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QrVerifierTest {
    private val signingTime = Instant.parse("2026-12-09T16:12:34Z")

    private class Signed(val xml: ByteArray, val qr: String)

    private fun sign(name: String, layout: QrLayout): Signed {
        val signed = InvoiceSigner.sign(Golden.bytes("invoices/$name.xml"), Golden.privateKey, Golden.certificate, signingTime, layout)
        return Signed(signed.xml.toByteArray(Charsets.UTF_8), signed.qr)
    }

    private fun sdkGolden(name: String): Signed {
        val xml = Golden.bytes("golden/$name.sdk-signed.xml")
        val doc = Golden.parse(xml)
        val ref = Golden.elements(doc, CAC, "AdditionalDocumentReference").single {
            it.getElementsByTagNameNS(CBC, "ID").item(0).textContent == "QR"
        }
        return Signed(xml, ref.getElementsByTagNameNS(CBC, "EmbeddedDocumentBinaryObject").item(0).textContent.trim())
    }

    private fun rebuild(fields: Map<Int, ByteArray>): String {
        val out = ByteArrayOutputStream()
        for ((tag, value) in fields.toSortedMap()) {
            out.write(tag)
            out.write(value.size)
            out.write(value)
        }
        return Base64.getEncoder().encodeToString(out.toByteArray())
    }

    private fun mutate(qr: String, change: MutableMap<Int, ByteArray>.() -> Unit): String {
        val fields = QrTlv.decodeFields(Base64.getDecoder().decode(qr)).toMutableMap()
        fields.change()
        return rebuild(fields)
    }

    private fun failedTags(qr: String, xml: ByteArray, layout: QrLayout) =
        QrVerifier.verifyQr(qr, xml, layout).failures.map { it.tag }.toSet()

    @Test
    fun signedInvoicesVerifyInBothLayouts() {
        for (name in listOf("simplified", "standard")) {
            for (layout in QrLayout.values()) {
                val signed = sign(name, layout)
                val result = QrVerifier.verifyQr(signed.qr, signed.xml, layout)
                assertTrue(result.valid, "$name $layout: ${result.failures}")
                assertEquals((1..9).toList(), result.checks.map { it.tag })
            }
        }
    }

    @Test
    fun officialSdkSignedInvoicesVerifyInSdkLayout() {
        for (name in listOf("simplified", "standard")) {
            val signed = sdkGolden(name)
            val result = QrVerifier.verifyQr(signed.qr, signed.xml, QrLayout.SDK_3_0_8)
            assertTrue(result.valid, "$name: ${result.failures}")
        }
    }

    @Test
    fun officialSdkQrTextVerifies() {
        val signed = sdkGolden("simplified")
        assertTrue(QrVerifier.verifyQr(Golden.text("golden/simplified.sdk-qr.txt"), signed.xml, QrLayout.SDK_3_0_8).valid)
    }

    @Test
    fun tamperedAmountInQrFailsTags4() {
        for (layout in QrLayout.values()) {
            val signed = sign("simplified", layout)
            val qr = mutate(signed.qr) { put(4, "9999.00".toByteArray()) }
            assertEquals(setOf(4), failedTags(qr, signed.xml, layout))
        }
    }

    @Test
    fun tamperedVatInQrFailsTag5() {
        val signed = sign("simplified", QrLayout.STANDARD)
        val qr = mutate(signed.qr) { put(5, "1.00".toByteArray()) }
        assertEquals(setOf(5), failedTags(qr, signed.xml, QrLayout.STANDARD))
    }

    @Test
    fun tamperedSellerVatAndTimestampFail() {
        val signed = sign("simplified", QrLayout.STANDARD)
        assertEquals(setOf(1), failedTags(mutate(signed.qr) { put(1, "Other Seller".toByteArray()) }, signed.xml, QrLayout.STANDARD))
        assertEquals(setOf(2), failedTags(mutate(signed.qr) { put(2, "300000000000003".toByteArray()) }, signed.xml, QrLayout.STANDARD))
        assertEquals(setOf(3), failedTags(mutate(signed.qr) { put(3, "2026-01-01T00:00:00".toByteArray()) }, signed.xml, QrLayout.STANDARD))
    }

    @Test
    fun tamperedInvoiceAmountFailsAmountAndHash() {
        val signed = sign("simplified", QrLayout.STANDARD)
        val xml = String(signed.xml, Charsets.UTF_8)
        val total = Regex("<cbc:TaxInclusiveAmount[^>]*>([^<]+)</cbc:TaxInclusiveAmount>").find(xml)!!.groupValues[1]
        val tampered = xml.replace(">$total</cbc:TaxInclusiveAmount>", ">7777.00</cbc:TaxInclusiveAmount>").toByteArray(Charsets.UTF_8)
        val failed = failedTags(signed.qr, tampered, QrLayout.STANDARD)
        assertTrue(4 in failed)
        assertTrue(6 in failed)
        assertTrue(7 in failed)
    }

    @Test
    fun wrongHashFailsTag6AndSignature() {
        for (layout in QrLayout.values()) {
            val signed = sign("simplified", layout)
            val qr = mutate(signed.qr) { put(6, Base64.getEncoder().encode(ByteArray(32) { 7 })) }
            val failed = failedTags(qr, signed.xml, layout)
            assertTrue(6 in failed, "$layout")
        }
    }

    @Test
    fun wrongKeyFails() {
        val other = Secp256k1.generateKeyPair().public.encoded
        val standard = sign("simplified", QrLayout.STANDARD)
        val failedStandard = failedTags(mutate(standard.qr) { put(8, other) }, standard.xml, QrLayout.STANDARD)
        assertTrue(7 in failedStandard)
        assertTrue(8 in failedStandard)
        val sdk = sign("simplified", QrLayout.SDK_3_0_8)
        val failedSdk = failedTags(mutate(sdk.qr) { put(7, other) }, sdk.xml, QrLayout.SDK_3_0_8)
        assertTrue(7 in failedSdk)
        assertTrue(8 in failedSdk)
    }

    @Test
    fun brokenSignatureFails() {
        val standard = sign("standard", QrLayout.STANDARD)
        val bad = mutate(standard.qr) { put(7, Base64.getEncoder().encode(ByteArray(70) { 3 })) }
        assertEquals(setOf(7), failedTags(bad, standard.xml, QrLayout.STANDARD))
        val flipped = mutate(standard.qr) {
            val sig = Base64.getDecoder().decode(getValue(7))
            sig[sig.size - 1] = (sig[sig.size - 1].toInt() xor 1).toByte()
            put(7, Base64.getEncoder().encode(sig))
        }
        assertEquals(setOf(7), failedTags(flipped, standard.xml, QrLayout.STANDARD))
        val sdk = sign("simplified", QrLayout.SDK_3_0_8)
        val sdkBad = mutate(sdk.qr) { put(9, ByteArray(32) { 5 }) }
        assertTrue(8 in failedTags(sdkBad, sdk.xml, QrLayout.SDK_3_0_8))
    }

    @Test
    fun missingTag9OnSimplifiedFails() {
        val signed = sign("simplified", QrLayout.STANDARD)
        val qr = mutate(signed.qr) { remove(9) }
        val result = QrVerifier.verifyQr(qr, signed.xml, QrLayout.STANDARD)
        assertEquals(setOf(9), result.failures.map { it.tag }.toSet())
        assertTrue(result.failures.single().reason.contains("missing tag 9"))
    }

    @Test
    fun wrongTag9OnSimplifiedFails() {
        val signed = sign("simplified", QrLayout.STANDARD)
        val qr = mutate(signed.qr) { put(9, ByteArray(70) { 9 }) }
        assertEquals(setOf(9), failedTags(qr, signed.xml, QrLayout.STANDARD))
    }

    @Test
    fun missingTag9OnStandardIsAccepted() {
        val signed = sign("standard", QrLayout.STANDARD)
        assertFalse(QrTlv.decodeFields(Base64.getDecoder().decode(signed.qr)).containsKey(9))
        assertTrue(QrVerifier.verifyQr(signed.qr, signed.xml, QrLayout.STANDARD).valid)
    }

    @Test
    fun missingTagsAreReported() {
        val signed = sign("simplified", QrLayout.STANDARD)
        for (tag in 1..8) {
            val qr = mutate(signed.qr) { remove(tag) }
            assertTrue(tag in failedTags(qr, signed.xml, QrLayout.STANDARD), "tag $tag")
        }
    }

    @Test
    fun wrongLayoutFailsWithoutThrowing() {
        val signed = sign("simplified", QrLayout.SDK_3_0_8)
        assertFalse(QrVerifier.verifyQr(signed.qr, signed.xml, QrLayout.STANDARD).valid)
        val standard = sign("simplified", QrLayout.STANDARD)
        assertFalse(QrVerifier.verifyQr(standard.qr, standard.xml, QrLayout.SDK_3_0_8).valid)
    }

    @Test
    fun badInputNeverThrows() {
        val signed = sign("simplified", QrLayout.STANDARD)
        assertFalse(QrVerifier.verifyQr("not base64 !!", signed.xml).valid)
        assertFalse(QrVerifier.verifyQr("", signed.xml).valid)
        assertFalse(QrVerifier.verifyQr(Base64.getEncoder().encodeToString(byteArrayOf(1, 50, 1)), signed.xml).valid)
        assertFalse(QrVerifier.verifyQr(signed.qr, "not xml".toByteArray()).valid)
        assertFalse(QrVerifier.verifyQr(signed.qr, ByteArray(0)).valid)
        assertFalse(QrVerifier.verifyQr(signed.qr, "<a/>".toByteArray()).valid)
    }

    @Test
    fun unsignedInvoiceStillChecksFieldsAndReportsTag9() {
        val xml = Golden.bytes("invoices/simplified.xml")
        val signed = sign("simplified", QrLayout.STANDARD)
        val result = QrVerifier.verifyQr(signed.qr, xml, QrLayout.STANDARD)
        assertEquals(setOf(9), result.failures.map { it.tag }.toSet())
    }
}
