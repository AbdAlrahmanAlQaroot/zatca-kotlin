package io.github.zatcakotlin

import io.github.zatcakotlin.hash.InvoiceHash
import io.github.zatcakotlin.qr.InvoiceQr
import io.github.zatcakotlin.qr.QrTlv
import kotlin.test.Test
import kotlin.test.assertEquals

class InvoiceQrTest {
    @Test
    fun timestampHasNoZoneSuffixWhenIssueTimeHasNone() {
        val data = InvoiceQr.basicFields(Golden.bytes("invoices/simplified.xml"))
        assertEquals("2026-12-01T10:20:30", data.timestamp)
    }

    @Test
    fun timestampKeepsZoneSuffixWhenIssueTimeHasOne() {
        val xml = String(Golden.bytes("invoices/simplified.xml"), Charsets.UTF_8)
            .replace("<cbc:IssueTime>10:20:30</cbc:IssueTime>", "<cbc:IssueTime>10:20:30Z</cbc:IssueTime>")
        assertEquals("2026-12-01T10:20:30Z", InvoiceQr.basicFields(xml.toByteArray(Charsets.UTF_8)).timestamp)
    }

    private fun tags(invoice: String): Set<Int> {
        val xml = Golden.bytes(invoice)
        val hash = InvoiceHash.digest(xml)
        val data = InvoiceQr.build(xml, hash, ByteArray(70) { 1 }, Golden.certificate)
        return QrTlv.decodeFields(QrTlv.encodeBytes(data)).keys
    }

    @Test
    fun standardInvoiceQrHasTagsOneToEight() {
        assertEquals((1..8).toSet(), tags("invoices/standard.xml"))
    }

    @Test
    fun simplifiedInvoiceQrHasTagsOneToNine() {
        assertEquals((1..9).toSet(), tags("invoices/simplified.xml"))
    }
}
