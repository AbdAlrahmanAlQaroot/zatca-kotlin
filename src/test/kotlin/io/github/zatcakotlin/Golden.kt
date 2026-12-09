package io.github.zatcakotlin

import io.github.zatcakotlin.sign.Secp256k1
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.Base64
import javax.xml.parsers.DocumentBuilderFactory

object Golden {
    const val DS = "http://www.w3.org/2000/09/xmldsig#"
    const val XADES = "http://uri.etsi.org/01903/v1.3.2#"
    const val CBC = "urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2"
    const val CAC = "urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
    const val EXT = "urn:oasis:names:specification:ubl:schema:xsd:CommonExtensionComponents-2"

    fun bytes(name: String): ByteArray =
        Golden::class.java.getResourceAsStream("/$name")?.use { it.readBytes() } ?: error("missing resource $name")

    fun text(name: String): String = String(bytes(name), Charsets.UTF_8).trim()

    val privateKey: PrivateKey by lazy { Secp256k1.privateKeyFromPkcs8(Base64.getDecoder().decode(text("golden/key.pk8.b64"))) }

    val certificate: X509Certificate by lazy { Secp256k1.certificateFromDer(Base64.getDecoder().decode(text("golden/cert.b64"))) }

    fun parse(xml: ByteArray): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(ByteArrayInputStream(xml))

    fun parse(xml: String): Document = parse(xml.toByteArray(Charsets.UTF_8))

    fun elements(doc: Document, ns: String, name: String): List<Element> =
        doc.getElementsByTagNameNS(ns, name).let { list -> (0 until list.length).map { list.item(it) as Element } }

    fun verifySha256WithEcdsa(certificate: X509Certificate, data: ByteArray, der: ByteArray): Boolean {
        val signature = Signature.getInstance("SHA256withECDSA", BouncyCastleProvider())
        signature.initVerify(certificate.publicKey)
        signature.update(data)
        return signature.verify(der)
    }
}
