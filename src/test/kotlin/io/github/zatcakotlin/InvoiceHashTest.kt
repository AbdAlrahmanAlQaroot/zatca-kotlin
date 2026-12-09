package io.github.zatcakotlin

import io.github.zatcakotlin.hash.InvoiceHash
import io.github.zatcakotlin.sign.Secp256k1
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class InvoiceHashTest {
    private val body = """<cbc:ID>SME00010</cbc:ID><cbc:IssueDate>2022-08-17</cbc:IssueDate>"""
    private val ns = """xmlns="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2" xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2" xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2" xmlns:ext="urn:oasis:names:specification:ubl:schema:xsd:CommonExtensionComponents-2""""
    private val plain = """<Invoice $ns>$body</Invoice>"""
    private val full = """<?xml version="1.0" encoding="UTF-8"?>
<Invoice $ns>
    <ext:UBLExtensions><ext:UBLExtension><ext:ExtensionContent>sig</ext:ExtensionContent></ext:UBLExtension></ext:UBLExtensions>
    $body
    <cac:AdditionalDocumentReference><cbc:ID>QR</cbc:ID><cac:Attachment><cbc:EmbeddedDocumentBinaryObject mimeCode="text/plain">AAAA</cbc:EmbeddedDocumentBinaryObject></cac:Attachment></cac:AdditionalDocumentReference>
    <cac:Signature><cbc:ID>urn:oasis:names:specification:ubl:signature:Invoice</cbc:ID></cac:Signature>
</Invoice>"""

    private val stripped = full
        .replace(Regex("<ext:UBLExtensions>.*?</ext:UBLExtensions>"), "")
        .replace(Regex("<cac:AdditionalDocumentReference>.*?</cac:AdditionalDocumentReference>"), "")
        .replace(Regex("<cac:Signature>.*?</cac:Signature>"), "")

    @Test
    fun firstInvoicePreviousHashIsBase64OfHexSha256OfZero() {
        val hex = MessageDigest.getInstance("SHA-256").digest("0".toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals(InvoiceHash.FIRST_INVOICE_PREVIOUS_HASH, Base64.getEncoder().encodeToString(hex.toByteArray()))
    }

    @Test
    fun removedNodesDoNotAffectHash() {
        val c = String(InvoiceHash.canonicalForm(full.toByteArray()))
        assertTrue(!c.contains("UBLExtensions") && !c.contains("Signature") && !c.contains("AdditionalDocumentReference"))
        assertContentEquals(InvoiceHash.digest(stripped), InvoiceHash.digest(full))
    }

    @Test
    fun otherAdditionalDocumentReferencesAreKept() {
        val icv = full.replace("<cbc:ID>QR</cbc:ID>", "<cbc:ID>ICV</cbc:ID>")
        assertNotEquals(InvoiceHash.base64(full), InvoiceHash.base64(icv))
        assertTrue(String(InvoiceHash.canonicalForm(icv.toByteArray())).contains("ICV"))
    }

    @Test
    fun contentChangeChangesHash() {
        assertNotEquals(InvoiceHash.base64(plain), InvoiceHash.base64(plain.replace("SME00010", "SME00011")))
    }

    @Test
    fun attributeOrderIsCanonicalised() {
        val a = """<Invoice $ns><cbc:Note b="2" a="1">x</cbc:Note></Invoice>"""
        val b = """<Invoice $ns><cbc:Note a="1" b="2">x</cbc:Note></Invoice>"""
        assertEquals(InvoiceHash.base64(a), InvoiceHash.base64(b))
    }

    @Test
    fun doctypeIsRejected() {
        val xml = """<?xml version="1.0"?><!DOCTYPE x [<!ENTITY e "v">]><Invoice $ns>&e;</Invoice>"""
        kotlin.test.assertFails { InvoiceHash.digest(xml) }
    }

    @Test
    fun secp256k1SignAndVerify() {
        val kp = Secp256k1.generateKeyPair()
        val digest = InvoiceHash.digest(full)
        val sig = Secp256k1.signDigest(kp.private, digest)
        assertTrue(Secp256k1.verifyDigest(Secp256k1.publicKeyFromSpki(Secp256k1.publicKeySpki(kp.public)), digest, sig))
        digest[0] = (digest[0] + 1).toByte()
        assertTrue(!Secp256k1.verifyDigest(kp.public, digest, sig))
    }
}
