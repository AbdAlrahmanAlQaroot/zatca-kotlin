package io.github.zatcakotlin

import io.github.zatcakotlin.qr.InvoiceQr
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
}
