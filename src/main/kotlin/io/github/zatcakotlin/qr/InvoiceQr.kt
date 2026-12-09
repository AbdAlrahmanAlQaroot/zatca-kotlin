package io.github.zatcakotlin.qr

import io.github.zatcakotlin.hash.InvoiceHash
import org.bouncycastle.asn1.x509.Certificate
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.security.cert.X509Certificate

public object InvoiceQr {
    private const val CAC_NS = "urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
    private const val CBC_NS = "urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2"

    public fun build(
        invoiceXml: ByteArray,
        invoiceHash: ByteArray,
        signature: ByteArray,
        certificate: X509Certificate,
    ): QrData {
        val basic = basicFields(invoiceXml)
        val cert = Certificate.getInstance(certificate.encoded)
        return basic.copy(
            invoiceHash = invoiceHash,
            signature = signature,
            publicKey = cert.subjectPublicKeyInfo.encoded,
            certificateSignature = if (isSimplified(invoiceXml)) cert.signature.bytes else null,
        )
    }

    public fun basicFields(invoiceXml: ByteArray): QrData {
        val root = InvoiceHash.parse(invoiceXml).documentElement
        val party = path(root, "AccountingSupplierParty", "Party")
        val sellerName = path(party, "PartyLegalEntity").let { text(it, "RegistrationName") }
        val vatNumber = path(party, "PartyTaxScheme").let { text(it, "CompanyID") }
        val issueDate = text(root, "IssueDate")
        val issueTime = text(root, "IssueTime")
        val total = text(path(root, "LegalMonetaryTotal"), "TaxInclusiveAmount")
        val vat = text(vatTaxTotal(root), "TaxAmount")
        val time = issueTime
        return QrData(sellerName, vatNumber, "${issueDate}T$time", total, vat)
    }

    private fun isSimplified(invoiceXml: ByteArray): Boolean =
        children(InvoiceHash.parse(invoiceXml).documentElement, CBC_NS, "InvoiceTypeCode")
            .firstOrNull()?.getAttribute("name")?.startsWith("02") == true

    private fun vatTaxTotal(root: Element): Element {
        val totals = children(root, CAC_NS, "TaxTotal")
        require(totals.isNotEmpty()) { "invoice has no cac:TaxTotal" }
        return totals.firstOrNull { children(it, CAC_NS, "TaxSubtotal").isEmpty() } ?: totals.first()
    }

    private fun children(parent: Element, ns: String, name: String): List<Element> {
        val result = mutableListOf<Element>()
        var c: Node? = parent.firstChild
        while (c != null) {
            if (c is Element && c.namespaceURI == ns && c.localName == name) result += c
            c = c.nextSibling
        }
        return result
    }

    private fun path(start: Element, vararg names: String): Element {
        var current = start
        for (n in names) {
            current = children(current, CAC_NS, n).firstOrNull() ?: throw IllegalArgumentException("missing cac:$n")
        }
        return current
    }

    private fun text(parent: Element, name: String): String =
        children(parent, CBC_NS, name).firstOrNull()?.textContent?.trim() ?: throw IllegalArgumentException("missing cbc:$name")
}
