package io.github.zatcakotlin.csr

import io.github.zatcakotlin.api.Environment
import io.github.zatcakotlin.sign.Secp256k1
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERUTF8String
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.ExtensionsGenerator
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequestBuilder
import org.bouncycastle.util.io.pem.PemObject
import java.io.StringWriter
import java.security.KeyPair
import java.util.Base64

public data class CsrConfig(
    val commonName: String,
    val organizationName: String,
    val organizationUnitName: String,
    val vatNumber: String,
    val solutionName: String,
    val model: String,
    val serialNumber: String,
    val invoiceType: String = "1100",
    val registeredAddress: String,
    val businessCategory: String,
    val countryCode: String = "SA",
) {
    init {
        require(VAT_PATTERN.matches(vatNumber)) { "vatNumber must be 15 digits starting and ending with 3" }
        require(INVOICE_TYPE_PATTERN.matches(invoiceType)) { "invoiceType must be 4 characters of 0 or 1, for example 1100" }
        require(countryCode == "SA") { "countryCode must be SA" }
        mapOf(
            "commonName" to commonName,
            "organizationName" to organizationName,
            "organizationUnitName" to organizationUnitName,
            "solutionName" to solutionName,
            "model" to model,
            "serialNumber" to serialNumber,
            "registeredAddress" to registeredAddress,
            "businessCategory" to businessCategory,
        ).forEach { (name, value) -> require(value.isNotBlank()) { "$name must not be blank" } }
        listOf(solutionName, model, serialNumber).forEach {
            require('|' !in it) { "solutionName, model and serialNumber must not contain '|'" }
        }
    }

    public val egsSerial: String get() = "1-$solutionName|2-$model|3-$serialNumber"

    private companion object {
        val VAT_PATTERN = Regex("^3\\d{13}3$")
        val INVOICE_TYPE_PATTERN = Regex("^[01]{4}$")
    }
}

public class CsrResult(
    public val keyPair: KeyPair,
    public val csrPem: String,
    public val csrBase64: String,
    public val privateKeyPem: String,
)

public object CsrGenerator {
    private val TEMPLATE_NAME_OID: ASN1ObjectIdentifier = ASN1ObjectIdentifier("1.3.6.1.4.1.311.20.2")

    private const val SIGNATURE_ALGORITHM = "SHA256withECDSA"
    private val REGISTERED_ADDRESS_OID = ASN1ObjectIdentifier("2.5.4.26")

    public fun generate(
        config: CsrConfig,
        environment: Environment,
        keyPair: KeyPair = Secp256k1.generateKeyPair(),
    ): CsrResult {
        val subject = X500NameBuilder(BCStyle.INSTANCE)
            .addRDN(BCStyle.C, config.countryCode)
            .addRDN(BCStyle.OU, config.organizationUnitName)
            .addRDN(BCStyle.O, config.organizationName)
            .addRDN(BCStyle.CN, config.commonName)
            .build()

        val directoryName = X500NameBuilder(BCStyle.INSTANCE)
            .addRDN(BCStyle.SURNAME, config.egsSerial)
            .addRDN(BCStyle.UID, config.vatNumber)
            .addRDN(BCStyle.T, config.invoiceType)
            .addRDN(REGISTERED_ADDRESS_OID, config.registeredAddress)
            .addRDN(BCStyle.BUSINESS_CATEGORY, config.businessCategory)
            .build()

        val extensions = ExtensionsGenerator()
        extensions.addExtension(TEMPLATE_NAME_OID, false, DERUTF8String(environment.templateName))
        extensions.addExtension(
            Extension.subjectAlternativeName,
            false,
            GeneralNames(GeneralName(GeneralName.directoryName, directoryName)),
        )

        val builder = JcaPKCS10CertificationRequestBuilder(subject, keyPair.public)
        builder.addAttribute(PKCSObjectIdentifiers.pkcs_9_at_extensionRequest, extensions.generate())
        val signer = JcaContentSignerBuilder(SIGNATURE_ALGORITHM).setProvider(provider).build(keyPair.private)
        val request = builder.build(signer)

        val csrPem = pem(PemObject("CERTIFICATE REQUEST", request.encoded))
        val keyPem = pem(PemObject("EC PRIVATE KEY", PrivateKeyInfo.getInstance(keyPair.private.encoded).parsePrivateKey().toASN1Primitive().encoded))
        val base64 = Base64.getEncoder().encodeToString(csrPem.toByteArray(Charsets.UTF_8))
        return CsrResult(keyPair, csrPem, base64, keyPem)
    }

    private val provider = org.bouncycastle.jce.provider.BouncyCastleProvider()

    private fun pem(obj: PemObject): String {
        val out = StringWriter()
        JcaPEMWriter(out).use { it.writeObject(obj) }
        return out.toString()
    }
}
