package io.github.zatcakotlin

import io.github.zatcakotlin.Golden.CAC
import io.github.zatcakotlin.Golden.CBC
import io.github.zatcakotlin.Golden.DS
import io.github.zatcakotlin.Golden.EXT
import io.github.zatcakotlin.Golden.XADES
import io.github.zatcakotlin.Golden.elements
import io.github.zatcakotlin.hash.InvoiceHash
import io.github.zatcakotlin.qr.QrLayout
import io.github.zatcakotlin.qr.QrTlv
import io.github.zatcakotlin.sign.InvoiceSigner
import org.apache.xml.security.Init
import org.apache.xml.security.c14n.Canonicalizer
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InvoiceSignerTest {
    private val invoices = listOf("simplified", "standard")
    private val signingTime = Instant.parse("2026-12-09T16:12:34Z")

    private fun invoice(name: String) = Golden.bytes("invoices/$name.xml")

    private fun sdkSigned(name: String) = Golden.parse(Golden.bytes("golden/$name.sdk-signed.xml"))

    private fun sign(name: String, layout: QrLayout = QrLayout.SDK_3_0_8) =
        InvoiceSigner.sign(invoice(name), Golden.privateKey, Golden.certificate, signingTime, layout)

    private fun id(reference: org.w3c.dom.Element) = reference.getElementsByTagNameNS(CBC, "ID").item(0).textContent

    private fun qrBinary(doc: org.w3c.dom.Document) =
        elements(doc, CAC, "AdditionalDocumentReference").single { id(it) == "QR" }
            .getElementsByTagNameNS(CBC, "EmbeddedDocumentBinaryObject").item(0) as org.w3c.dom.Element

    private fun digestValues(doc: org.w3c.dom.Document) =
        elements(doc, DS, "Reference").map { it.getElementsByTagNameNS(DS, "DigestValue").item(0).textContent }

    @Test
    fun invoiceHashMatchesSdk() {
        for (name in invoices) {
            assertEquals(Golden.text("golden/$name.sdk-hash.txt"), InvoiceHash.base64(invoice(name)))
            assertEquals(Golden.text("golden/$name.sdk-hash.txt"), InvoiceHash.base64(Golden.bytes("golden/$name.sdk-signed.xml")))
        }
    }

    @Test
    fun signatureValueVerifiesOverInvoiceHashBytesLikeSdk() {
        for (name in invoices) {
            val sdkDoc = sdkSigned(name)
            val sdkHash = Base64.getDecoder().decode(Golden.text("golden/$name.sdk-hash.txt"))
            val sdkSignature = Base64.getDecoder().decode(elements(sdkDoc, DS, "SignatureValue").single().textContent)
            assertTrue(Golden.verifySha256WithEcdsa(Golden.certificate, sdkHash, sdkSignature))

            val signed = sign(name)
            val doc = Golden.parse(signed.xml)
            val signature = Base64.getDecoder().decode(elements(doc, DS, "SignatureValue").single().textContent)
            assertContentEquals(signed.signatureValue, signature)
            assertContentEquals(sdkHash, signed.invoiceHash)
            assertTrue(Golden.verifySha256WithEcdsa(Golden.certificate, signed.invoiceHash, signature))
        }
    }

    @Test
    fun signatureValueIsNotOverCanonicalSignedInfo() {
        Init.init()
        val signed = sign("simplified")
        val doc = Golden.parse(signed.xml)
        val out = ByteArrayOutputStream()
        Canonicalizer.getInstance(Canonicalizer.ALGO_ID_C14N11_OMIT_COMMENTS)
            .canonicalizeSubtree(elements(doc, DS, "SignedInfo").single(), out)
        assertFalse(Golden.verifySha256WithEcdsa(Golden.certificate, out.toByteArray(), signed.signatureValue))
    }

    @Test
    fun signedPropertiesDigestMatchesSdkForItsFixedSigningTime() {
        for (name in invoices) {
            val doc = sdkSigned(name)
            val properties = elements(doc, XADES, "SignedProperties").single()
            assertEquals(digestValues(doc)[1], InvoiceSigner.signedPropertiesDigest(properties))
        }
    }

    @Test
    fun certificateDigestIssuerNameAndSerialMatchSdk() {
        for (name in invoices) {
            val sdkDoc = sdkSigned(name)
            val doc = Golden.parse(sign(name).xml)
            fun first(d: org.w3c.dom.Document, ns: String, local: String) = elements(d, ns, local).single().textContent
            assertEquals(first(sdkDoc, DS, "X509IssuerName"), first(doc, DS, "X509IssuerName"))
            assertEquals(first(sdkDoc, DS, "X509SerialNumber"), first(doc, DS, "X509SerialNumber"))
            assertEquals(first(sdkDoc, DS, "X509Certificate"), first(doc, DS, "X509Certificate"))
            val sdkCertDigest = elements(sdkDoc, XADES, "CertDigest").single().getElementsByTagNameNS(DS, "DigestValue").item(0).textContent
            val certDigest = elements(doc, XADES, "CertDigest").single().getElementsByTagNameNS(DS, "DigestValue").item(0).textContent
            assertEquals(sdkCertDigest, certDigest)
            assertEquals(digestValues(sdkDoc)[0], digestValues(doc)[0])
        }
    }

    @Test
    fun signingTimeFormatMatchesSdk() {
        val sdkTime = elements(sdkSigned("simplified"), XADES, "SigningTime").single().textContent
        assertTrue(Regex("\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ").matches(sdkTime))
        assertEquals("2026-12-09T16:12:34Z", InvoiceSigner.formatSigningTime(Instant.parse("2026-12-09T16:12:34.987Z")))
        assertEquals(sdkTime.length, elements(Golden.parse(sign("simplified").xml), XADES, "SigningTime").single().textContent.length)
    }

    @Test
    fun structureMatchesSdkOutput() {
        for (name in invoices) {
            val sdkDoc = sdkSigned(name)
            val doc = Golden.parse(sign(name).xml)
            fun tags(d: org.w3c.dom.Document, ns: String, local: String, attr: String) =
                elements(d, ns, local).map { it.getAttribute(attr) }
            assertEquals(tags(sdkDoc, DS, "Reference", "URI"), tags(doc, DS, "Reference", "URI"))
            assertEquals(tags(sdkDoc, DS, "Reference", "Type"), tags(doc, DS, "Reference", "Type"))
            assertEquals(tags(sdkDoc, DS, "Transform", "Algorithm"), tags(doc, DS, "Transform", "Algorithm"))
            assertEquals(elements(sdkDoc, DS, "XPath").map { it.textContent }, elements(doc, DS, "XPath").map { it.textContent })
            assertEquals(tags(sdkDoc, DS, "SignatureMethod", "Algorithm"), tags(doc, DS, "SignatureMethod", "Algorithm"))
            assertEquals(tags(sdkDoc, DS, "CanonicalizationMethod", "Algorithm"), tags(doc, DS, "CanonicalizationMethod", "Algorithm"))
            assertEquals(
                elements(sdkDoc, CAC, "AdditionalDocumentReference").map { it.getElementsByTagNameNS(CBC, "ID").item(0).textContent },
                elements(doc, CAC, "AdditionalDocumentReference").map { it.getElementsByTagNameNS(CBC, "ID").item(0).textContent },
            )
            assertEquals(
                elements(sdkDoc, CAC, "Signature").single().getElementsByTagNameNS(CBC, "SignatureMethod").item(0).textContent,
                elements(doc, CAC, "Signature").single().getElementsByTagNameNS(CBC, "SignatureMethod").item(0).textContent,
            )
            assertEquals(elements(sdkDoc, EXT, "ExtensionURI").single().textContent, elements(doc, EXT, "ExtensionURI").single().textContent)
        }
    }

    @Test
    fun invoiceDigestEqualsInvoiceHashOfSignedOutput() {
        val signed = sign("simplified")
        assertEquals(InvoiceHash.base64(signed.xml), digestValues(Golden.parse(signed.xml))[0])
        assertEquals(InvoiceHash.base64(invoice("simplified")), digestValues(Golden.parse(signed.xml))[0])
    }

    @Test
    fun qrMatchesSdkTagLayout() {
        val sdkFields = QrTlv.decodeFields(Base64.getDecoder().decode(Golden.text("golden/simplified.sdk-qr.txt")))
        val signed = sign("simplified")
        val doc = Golden.parse(signed.xml)
        val qrNode = qrBinary(doc)
        assertEquals("text/plain", qrNode.getAttribute("mimeCode"))
        assertEquals(signed.qr, qrNode.textContent)
        val fields = QrTlv.decodeFields(Base64.getDecoder().decode(signed.qr))
        assertEquals((1..9).toList(), fields.keys.toList())
        for (tag in listOf(1, 2, 4, 5, 6, 7)) assertContentEquals(sdkFields[tag], fields[tag], "tag $tag")
        assertEquals(sdkFields.getValue(3).toString(Charsets.UTF_8).removeSuffix("Z"), fields.getValue(3).toString(Charsets.UTF_8))
        assertEquals(Base64.getEncoder().encodeToString(signed.invoiceHash), fields.getValue(6).toString(Charsets.UTF_8))
        assertEquals(44, fields.getValue(6).size)
        assertContentEquals(Golden.certificate.publicKey.encoded, fields[7])
        val decoded = QrTlv.decode(signed.qr, QrLayout.SDK_3_0_8)
        assertContentEquals(signed.signatureValue, decoded.signature)
        assertEquals("2026-12-01T10:20:30", decoded.timestamp)
    }

    @Test
    fun standardQrTag7IsSignatureValueTextAndVerifies() {
        val signed = sign("simplified", QrLayout.STANDARD)
        val doc = Golden.parse(signed.xml)
        val signatureValue = elements(doc, DS, "SignatureValue").single().textContent
        val fields = QrTlv.decodeFields(Base64.getDecoder().decode(qrBinary(doc).textContent))
        assertEquals((1..9).toList(), fields.keys.toList())
        assertEquals(signatureValue, fields.getValue(7).toString(Charsets.US_ASCII))
        val hash = Base64.getDecoder().decode(fields.getValue(6).toString(Charsets.US_ASCII))
        assertEquals(32, hash.size)
        assertTrue(Golden.verifySha256WithEcdsa(Golden.certificate, hash, Base64.getDecoder().decode(fields.getValue(7).toString(Charsets.US_ASCII))))
        assertContentEquals(signed.invoiceHash, hash)
    }

    @Test
    fun standardQrTags8And9AreCertificateKeyAndCertificateSignature() {
        val signed = sign("simplified", QrLayout.STANDARD)
        val fields = QrTlv.decodeFields(Base64.getDecoder().decode(signed.qr))
        assertContentEquals(Golden.certificate.publicKey.encoded, fields[8])
        assertContentEquals(Golden.certificate.signature, fields[9])
        for (tag in 1..5) assertContentEquals(QrTlv.decodeFields(Base64.getDecoder().decode(sign("simplified").qr))[tag], fields[tag], "tag $tag")
    }

    @Test
    fun standardQrIsDefaultAndDiffersFromSdkLayout() {
        val default = InvoiceSigner.sign(invoice("simplified"), Golden.privateKey, Golden.certificate, signingTime)
        val fields = QrTlv.decodeFields(Base64.getDecoder().decode(default.qr))
        assertContentEquals(Golden.certificate.publicKey.encoded, fields[8])
        val decoded = QrTlv.decode(default.qr)
        assertContentEquals(default.signatureValue, decoded.signature)
        assertContentEquals(Golden.certificate.signature, decoded.certificateSignature)
    }

    @Test
    fun hashIsStableAcrossSigningAndResigning() {
        val signed = sign("simplified")
        assertContentEquals(InvoiceHash.digest(invoice("simplified")), InvoiceHash.digest(signed.xml))
        val again = InvoiceSigner.sign(signed.xml.toByteArray(), Golden.privateKey, Golden.certificate, signingTime, QrLayout.SDK_3_0_8)
        assertContentEquals(InvoiceHash.digest(invoice("simplified")), InvoiceHash.digest(again.xml))
        val doc = Golden.parse(again.xml)
        assertEquals(1, elements(doc, DS, "Signature").size)
        assertEquals(1, elements(doc, EXT, "UBLExtension").size)
        assertEquals(1, elements(doc, CAC, "Signature").size)
        assertEquals(1, elements(doc, CAC, "AdditionalDocumentReference").count { id(it) == "QR" })
        assertEquals(1, elements(doc, CAC, "AdditionalDocumentReference").count { id(it) == "PIH" })
    }

    @Test
    fun certificateRoundTripsThroughDer() {
        val back = io.github.zatcakotlin.sign.Secp256k1.certificateFromDer(Golden.certificate.encoded)
        assertEquals(Golden.certificate.serialNumber, back.serialNumber)
    }
}
