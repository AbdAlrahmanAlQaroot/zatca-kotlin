package io.github.zatcakotlin.sign

import io.github.zatcakotlin.hash.InvoiceHash
import io.github.zatcakotlin.qr.InvoiceQr
import io.github.zatcakotlin.qr.QrLayout
import io.github.zatcakotlin.qr.QrTlv
import org.apache.xml.security.Init
import org.apache.xml.security.c14n.Canonicalizer
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

public class SignedInvoice(
    public val xml: String,
    public val invoiceHash: ByteArray,
    public val signatureValue: ByteArray,
    public val qr: String,
)

public object InvoiceSigner {
    private const val EXT = "urn:oasis:names:specification:ubl:schema:xsd:CommonExtensionComponents-2"
    private const val CAC = "urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
    private const val CBC = "urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2"
    private const val SIG = "urn:oasis:names:specification:ubl:schema:xsd:CommonSignatureComponents-2"
    private const val SAC = "urn:oasis:names:specification:ubl:schema:xsd:SignatureAggregateComponents-2"
    private const val SBC = "urn:oasis:names:specification:ubl:schema:xsd:SignatureBasicComponents-2"
    private const val DS = "http://www.w3.org/2000/09/xmldsig#"
    private const val XADES = "http://uri.etsi.org/01903/v1.3.2#"
    private const val XMLNS = "http://www.w3.org/2000/xmlns/"

    private const val XADES_EXTENSION_URI = "urn:oasis:names:specification:ubl:dsig:enveloped:xades"
    private const val SIGNATURE_ID = "urn:oasis:names:specification:ubl:signature:Invoice"
    private const val C14N11 = "http://www.w3.org/2006/12/xml-c14n11"
    private const val ECDSA_SHA256 = "http://www.w3.org/2001/04/xmldsig-more#ecdsa-sha256"
    private const val SHA256 = "http://www.w3.org/2001/04/xmlenc#sha256"
    private const val XPATH = "http://www.w3.org/TR/1999/REC-xpath-19991116"
    private const val SIGNED_PROPERTIES_ID = "xadesSignedProperties"

    private val signingTimeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

    init {
        Init.init()
    }

    public fun sign(
        invoiceXml: ByteArray,
        privateKey: PrivateKey,
        certificate: X509Certificate,
        signingTime: Instant = Instant.now(),
        qrLayout: QrLayout = QrLayout.STANDARD,
    ): SignedInvoice {
        val invoiceHash = InvoiceHash.digest(invoiceXml)
        val doc = InvoiceHash.parse(invoiceXml)
        val root = doc.documentElement

        val signatureElement = insertExtension(doc, root)
        buildSignatureBody(doc, signatureElement, invoiceHash, certificate, signingTime)
        val signature = Secp256k1.signDigest(privateKey, sha256(invoiceHash))
        signatureElement.getElementsByTagNameNS(DS, "SignatureValue").item(0).textContent = base64(signature)

        val qrValue = QrTlv.encode(InvoiceQr.build(invoiceXml, invoiceHash, signature, certificate), qrLayout)
        ensureCacSignature(doc, root)
        ensureQr(doc, root, qrValue)

        return SignedInvoice(serialize(doc), invoiceHash, signature, qrValue)
    }

    internal fun certificateDigest(certificate: X509Certificate): String =
        base64(hex(sha256(base64(certificate.encoded).toByteArray(Charsets.UTF_8))).toByteArray(Charsets.UTF_8))

    internal fun signedPropertiesDigest(signedProperties: Element): String {
        val standalone = standaloneCopy(signedProperties)
        return base64(hex(sha256(signedPropertiesBytes(standalone))).toByteArray(Charsets.UTF_8))
    }

    internal fun signedPropertiesBytes(standalone: Element): ByteArray {
        val out = ByteArrayOutputStream()
        Canonicalizer.getInstance(Canonicalizer.ALGO_ID_C14N_EXCL_OMIT_COMMENTS).canonicalizeSubtree(standalone, out)
        return out.toString(Charsets.UTF_8).replace("></ds:DigestMethod>", "/>").toByteArray(Charsets.UTF_8)
    }

    internal fun formatIssuerName(certificate: X509Certificate): String =
        certificate.issuerX500Principal.name.replace(Regex("(?<!\\\\),"), ", ")

    internal fun formatSigningTime(time: Instant): String = signingTimeFormat.format(time.truncatedTo(java.time.temporal.ChronoUnit.SECONDS))

    private fun standaloneCopy(element: Element): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        val fresh = factory.newDocumentBuilder().newDocument()
        val copy = fresh.importNode(element, true) as Element
        fresh.appendChild(copy)
        copy.setAttributeNS(XMLNS, "xmlns:xades", XADES)
        copy.setAttributeNS(XMLNS, "xmlns:ds", DS)
        return copy
    }

    private fun insertExtension(doc: Document, root: Element): Element {
        var extensions = child(root, EXT, "UBLExtensions")
        if (extensions == null) {
            extensions = create(doc, root, EXT, "ext", "UBLExtensions", attach = false)
            root.insertBefore(extensions, root.firstChild)
            declare(extensions, "ext", EXT)
        }
        var c: Node? = extensions.firstChild
        while (c != null) {
            val next = c.nextSibling
            if (c is Element && c.namespaceURI == EXT && c.localName == "UBLExtension" &&
                child(c, EXT, "ExtensionURI")?.textContent?.trim() == XADES_EXTENSION_URI
            ) {
                extensions.removeChild(c)
            }
            c = next
        }
        val extension = add(doc, extensions, EXT, "ext", "UBLExtension")
        add(doc, extension, EXT, "ext", "ExtensionURI").textContent = XADES_EXTENSION_URI
        val content = add(doc, extension, EXT, "ext", "ExtensionContent")
        val docSignatures = add(doc, content, SIG, "sig", "UBLDocumentSignatures")
        declare(docSignatures, "sac", SAC)
        declare(docSignatures, "sbc", SBC)
        val info = add(doc, docSignatures, SAC, "sac", "SignatureInformation")
        add(doc, info, CBC, "cbc", "ID").textContent = "urn:oasis:names:specification:ubl:signature:1"
        add(doc, info, SBC, "sbc", "ReferencedSignatureID").textContent = SIGNATURE_ID
        val signature = add(doc, info, DS, "ds", "Signature")
        signature.setAttribute("Id", "signature")
        return signature
    }

    private fun buildSignatureBody(
        doc: Document,
        signature: Element,
        invoiceHash: ByteArray,
        certificate: X509Certificate,
        signingTime: Instant,
    ): Element {
        val signedInfo = add(doc, signature, DS, "ds", "SignedInfo")
        add(doc, signedInfo, DS, "ds", "CanonicalizationMethod").setAttribute("Algorithm", C14N11)
        add(doc, signedInfo, DS, "ds", "SignatureMethod").setAttribute("Algorithm", ECDSA_SHA256)

        val invoiceRef = add(doc, signedInfo, DS, "ds", "Reference")
        invoiceRef.setAttribute("Id", "invoiceSignedData")
        invoiceRef.setAttribute("URI", "")
        val transforms = add(doc, invoiceRef, DS, "ds", "Transforms")
        for (expr in listOf(
            "not(//ancestor-or-self::ext:UBLExtensions)",
            "not(//ancestor-or-self::cac:Signature)",
            "not(//ancestor-or-self::cac:AdditionalDocumentReference[cbc:ID='QR'])",
        )) {
            val t = add(doc, transforms, DS, "ds", "Transform")
            t.setAttribute("Algorithm", XPATH)
            add(doc, t, DS, "ds", "XPath").textContent = expr
        }
        add(doc, transforms, DS, "ds", "Transform").setAttribute("Algorithm", C14N11)
        add(doc, invoiceRef, DS, "ds", "DigestMethod").setAttribute("Algorithm", SHA256)
        add(doc, invoiceRef, DS, "ds", "DigestValue").textContent = base64(invoiceHash)

        val propsRef = add(doc, signedInfo, DS, "ds", "Reference")
        propsRef.setAttribute("Type", "http://www.w3.org/2000/09/xmldsig#SignatureProperties")
        propsRef.setAttribute("URI", "#$SIGNED_PROPERTIES_ID")
        add(doc, propsRef, DS, "ds", "DigestMethod").setAttribute("Algorithm", SHA256)
        val propsDigest = add(doc, propsRef, DS, "ds", "DigestValue")

        add(doc, signature, DS, "ds", "SignatureValue")
        val keyInfo = add(doc, signature, DS, "ds", "KeyInfo")
        val x509 = add(doc, keyInfo, DS, "ds", "X509Data")
        add(doc, x509, DS, "ds", "X509Certificate").textContent = base64(certificate.encoded)

        val obj = add(doc, signature, DS, "ds", "Object")
        val qualifying = add(doc, obj, XADES, "xades", "QualifyingProperties")
        qualifying.setAttribute("Target", "signature")
        val signedProperties = add(doc, qualifying, XADES, "xades", "SignedProperties")
        signedProperties.setAttribute("Id", SIGNED_PROPERTIES_ID)
        val ssp = add(doc, signedProperties, XADES, "xades", "SignedSignatureProperties")
        add(doc, ssp, XADES, "xades", "SigningTime").textContent = formatSigningTime(signingTime)
        val cert = add(doc, add(doc, ssp, XADES, "xades", "SigningCertificate"), XADES, "xades", "Cert")
        val certDigest = add(doc, cert, XADES, "xades", "CertDigest")
        add(doc, certDigest, DS, "ds", "DigestMethod").setAttribute("Algorithm", SHA256)
        add(doc, certDigest, DS, "ds", "DigestValue").textContent = certificateDigest(certificate)
        val issuerSerial = add(doc, cert, XADES, "xades", "IssuerSerial")
        add(doc, issuerSerial, DS, "ds", "X509IssuerName").textContent = formatIssuerName(certificate)
        add(doc, issuerSerial, DS, "ds", "X509SerialNumber").textContent = certificate.serialNumber.toString()

        propsDigest.textContent = signedPropertiesDigest(signedProperties)
        return signedInfo
    }

    private fun ensureCacSignature(doc: Document, root: Element) {
        if (child(root, CAC, "Signature") != null) return
        val signature = create(doc, root, CAC, "cac", "Signature", attach = false)
        insertBeforeFirstOf(root, signature, "AccountingSupplierParty", "AccountingCustomerParty")
        declare(signature, "cac", CAC)
        add(doc, signature, CBC, "cbc", "ID").textContent = SIGNATURE_ID
        add(doc, signature, CBC, "cbc", "SignatureMethod").textContent = XADES_EXTENSION_URI
    }

    private fun ensureQr(doc: Document, root: Element, qrValue: String) {
        val existing = children(root, CAC, "AdditionalDocumentReference").firstOrNull {
            child(it, CBC, "ID")?.textContent?.trim() == "QR"
        }
        if (existing != null) {
            val binary = existing.getElementsByTagNameNS(CBC, "EmbeddedDocumentBinaryObject").item(0)
            if (binary != null) {
                binary.textContent = qrValue
                return
            }
            root.removeChild(existing)
        }
        val ref = create(doc, root, CAC, "cac", "AdditionalDocumentReference", attach = false)
        val last = children(root, CAC, "AdditionalDocumentReference").lastOrNull()
        if (last != null) root.insertBefore(ref, last.nextSibling)
        else insertBeforeFirstOf(root, ref, "ProjectReference", "Signature", "AccountingSupplierParty", "AccountingCustomerParty")
        declare(ref, "cac", CAC)
        add(doc, ref, CBC, "cbc", "ID").textContent = "QR"
        val attachment = add(doc, ref, CAC, "cac", "Attachment")
        val binary = add(doc, attachment, CBC, "cbc", "EmbeddedDocumentBinaryObject")
        binary.setAttribute("mimeCode", "text/plain")
        binary.textContent = qrValue
    }

    private fun insertBeforeFirstOf(root: Element, node: Node, vararg names: String) {
        var c: Node? = root.firstChild
        while (c != null) {
            if (c is Element && c.namespaceURI == CAC && c.localName in names) {
                root.insertBefore(node, c)
                return
            }
            c = c.nextSibling
        }
        root.appendChild(node)
    }

    private fun create(doc: Document, parent: Element, ns: String, prefix: String, name: String, attach: Boolean = true): Element {
        val e = doc.createElementNS(ns, "$prefix:$name")
        if (attach) {
            parent.appendChild(e)
            declare(e, prefix, ns)
        }
        return e
    }

    private fun add(doc: Document, parent: Element, ns: String, prefix: String, name: String): Element =
        create(doc, parent, ns, prefix, name)

    private fun declare(e: Element, prefix: String, ns: String) {
        if (e.lookupNamespaceURI(prefix) != ns) e.setAttributeNS(XMLNS, "xmlns:$prefix", ns)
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

    private fun child(parent: Element, ns: String, name: String): Element? = children(parent, ns, name).firstOrNull()

    private fun serialize(doc: Document): String {
        doc.xmlStandalone = true
        val factory = TransformerFactory.newInstance()
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        val transformer = factory.newTransformer()
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8")
        transformer.setOutputProperty(OutputKeys.INDENT, "no")
        val out = ByteArrayOutputStream()
        transformer.transform(DOMSource(doc), StreamResult(out))
        return out.toString(Charsets.UTF_8)
    }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
}
