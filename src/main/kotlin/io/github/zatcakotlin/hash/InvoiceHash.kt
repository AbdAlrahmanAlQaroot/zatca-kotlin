package io.github.zatcakotlin.hash

import org.apache.xml.security.Init
import org.apache.xml.security.c14n.Canonicalizer
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

public object InvoiceHash {
    public const val FIRST_INVOICE_PREVIOUS_HASH: String =
        "NWZlY2ViNjZmZmM4NmYzOGQ5NTI3ODZjNmQ2OTZjNzljMmRiYzIzOWRkNGU5MWI0NjcyOWQ3M2EyN2ZiNTdlOQ=="

    private const val UBL_EXTENSION_NS = "urn:oasis:names:specification:ubl:schema:xsd:CommonExtensionComponents-2"
    private const val CAC_NS = "urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
    private const val CBC_NS = "urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2"

    init {
        Init.init()
    }

    public fun digest(xml: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(canonicalForm(xml))

    public fun digest(xml: String): ByteArray = digest(xml.toByteArray(Charsets.UTF_8))

    public fun base64(xml: ByteArray): String = Base64.getEncoder().encodeToString(digest(xml))

    public fun base64(xml: String): String = Base64.getEncoder().encodeToString(digest(xml))

    public fun canonicalForm(xml: ByteArray): ByteArray {
        val doc = parse(xml)
        stripNonHashedNodes(doc)
        val out = ByteArrayOutputStream()
        Canonicalizer.getInstance(Canonicalizer.ALGO_ID_C14N11_OMIT_COMMENTS).canonicalizeSubtree(doc, out)
        return out.toByteArray()
    }

    internal fun parse(xml: ByteArray): Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(xml))
    }

    private fun stripNonHashedNodes(doc: Document) {
        val root = doc.documentElement
        val toRemove = mutableListOf<Node>()
        var child: Node? = root.firstChild
        while (child != null) {
            if (child is Element) {
                val ns = child.namespaceURI
                val name = child.localName
                when {
                    ns == UBL_EXTENSION_NS && name == "UBLExtensions" -> toRemove += child
                    ns == CAC_NS && name == "Signature" -> toRemove += child
                    ns == CAC_NS && name == "AdditionalDocumentReference" && idOf(child) == "QR" -> toRemove += child
                }
            }
            child = child.nextSibling
        }
        toRemove.forEach { it.parentNode.removeChild(it) }
    }

    private fun idOf(ref: Element): String? {
        var c: Node? = ref.firstChild
        while (c != null) {
            if (c is Element && c.namespaceURI == CBC_NS && c.localName == "ID") return c.textContent.trim()
            c = c.nextSibling
        }
        return null
    }
}
