package io.github.zatcakotlin

import io.github.zatcakotlin.api.Environment
import io.github.zatcakotlin.csr.CsrConfig
import io.github.zatcakotlin.csr.CsrGenerator
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1String
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.Extensions
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter
import org.bouncycastle.openssl.PEMKeyPair
import org.bouncycastle.pkcs.PKCS10CertificationRequest
import org.bouncycastle.pkcs.jcajce.JcaPKCS10CertificationRequest
import java.io.StringReader
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CsrGeneratorTest {
    private fun config(vat: String = "399999999900003", type: String = "1100") = CsrConfig(
        commonName = "TST-886431145-399999999900003",
        organizationName = "Maximum Speed Tech Supply LTD",
        organizationUnitName = "Riyadh Branch",
        vatNumber = vat,
        solutionName = "TST",
        model = "TST",
        serialNumber = "ed22f1d8-e6a2-1118-9b58-d9a8f11e445f",
        invoiceType = type,
        registeredAddress = "RRRD2929",
        businessCategory = "Supply activities",
    )

    private fun parse(pem: String): PKCS10CertificationRequest =
        PEMParser(StringReader(pem)).use { it.readObject() as PKCS10CertificationRequest }

    private fun extensions(csr: PKCS10CertificationRequest): Extensions =
        Extensions.getInstance(csr.getAttributes(PKCSObjectIdentifiers.pkcs_9_at_extensionRequest).single().attrValues.getObjectAt(0))

    @Test
    fun subjectAndSignature() {
        val result = CsrGenerator.generate(config(), Environment.SANDBOX)
        val csr = parse(result.csrPem)
        val subject = csr.subject
        assertEquals("SA", subject.getRDNs(BCStyle.C).single().first.value.toString())
        assertEquals("Riyadh Branch", subject.getRDNs(BCStyle.OU).single().first.value.toString())
        assertEquals("Maximum Speed Tech Supply LTD", subject.getRDNs(BCStyle.O).single().first.value.toString())
        assertEquals("TST-886431145-399999999900003", subject.getRDNs(BCStyle.CN).single().first.value.toString())
        val jca = JcaPKCS10CertificationRequest(csr)
        assertEquals(result.keyPair.public, jca.publicKey)
        assertEquals("1.2.840.10045.4.3.2", csr.signatureAlgorithm.algorithm.id)
        assertTrue(csr.isSignatureValid(org.bouncycastle.operator.jcajce.JcaContentVerifierProviderBuilder().setProvider(org.bouncycastle.jce.provider.BouncyCastleProvider()).build(jca.publicKey)))
    }

    @Test
    fun templateNamePerEnvironment() {
        val expected = mapOf(
            Environment.SANDBOX to "TSTZATCA-Code-Signing",
            Environment.SIMULATION to "PREZATCA-Code-Signing",
            Environment.PRODUCTION to "ZATCA-Code-Signing",
        )
        for ((env, name) in expected) {
            val csr = parse(CsrGenerator.generate(config(), env).csrPem)
            val ext = extensions(csr).getExtension(ASN1ObjectIdentifier("1.3.6.1.4.1.311.20.2"))
            val value = org.bouncycastle.asn1.ASN1Primitive.fromByteArray(ext.extnValue.octets)
            assertTrue(value is org.bouncycastle.asn1.DERUTF8String)
            assertEquals(name, (value as ASN1String).string)
        }
    }

    @Test
    fun subjectAlternativeNameCarriesEgsFields() {
        val csr = parse(CsrGenerator.generate(config(), Environment.SIMULATION).csrPem)
        val san = GeneralNames.getInstance(extensions(csr).getExtension(Extension.subjectAlternativeName).parsedValue)
        val dir = X500Name.getInstance(san.names.single().name)
        fun v(oid: ASN1ObjectIdentifier) = dir.getRDNs(oid).single().first.value.toString()
        assertEquals("1-TST|2-TST|3-ed22f1d8-e6a2-1118-9b58-d9a8f11e445f", v(BCStyle.SURNAME))
        assertEquals("399999999900003", v(BCStyle.UID))
        assertEquals("1100", v(BCStyle.T))
        assertEquals("RRRD2929", v(ASN1ObjectIdentifier("2.5.4.26")))
        assertEquals("Supply activities", v(BCStyle.BUSINESS_CATEGORY))
    }

    @Test
    fun base64FormIsBase64OfPem() {
        val result = CsrGenerator.generate(config(), Environment.SANDBOX)
        assertEquals(result.csrPem, String(Base64.getDecoder().decode(result.csrBase64), Charsets.UTF_8))
        assertTrue(result.csrPem.startsWith("-----BEGIN CERTIFICATE REQUEST-----"))
    }

    @Test
    fun privateKeyPemParsesBackToSameKey() {
        val result = CsrGenerator.generate(config(), Environment.SANDBOX)
        assertTrue(result.privateKeyPem.startsWith("-----BEGIN EC PRIVATE KEY-----"))
        val parsed = PEMParser(StringReader(result.privateKeyPem)).use { it.readObject() as PEMKeyPair }
        val key = JcaPEMKeyConverter().getKeyPair(parsed)
        assertEquals((result.keyPair.private as java.security.interfaces.ECPrivateKey).s, (key.private as java.security.interfaces.ECPrivateKey).s)
    }

    @Test
    fun rejectsBadVatNumbers() {
        for (bad in listOf("299999999900003", "399999999900002", "39999999990003", "3999999999000033", "3999999999a0003", ""))
            assertFailsWith<IllegalArgumentException>(bad) { config(vat = bad) }
    }

    @Test
    fun rejectsBadInvoiceTypeAndBlankFields() {
        assertFailsWith<IllegalArgumentException> { config(type = "1200") }
        assertFailsWith<IllegalArgumentException> { config(type = "110") }
        assertFailsWith<IllegalArgumentException> { config().copy(commonName = " ") }
        assertFailsWith<IllegalArgumentException> { config().copy(serialNumber = "a|b") }
    }

    private fun sdkConfig(): CsrConfig {
        val p = java.util.Properties().apply { load(java.io.StringReader(Golden.text("golden/csr.properties"))) }
        val parts = p.getProperty("csr.serial.number").split("|").map { it.substringAfter("-") }
        return CsrConfig(
            commonName = p.getProperty("csr.common.name"),
            organizationName = p.getProperty("csr.organization.name"),
            organizationUnitName = p.getProperty("csr.organization.unit.name"),
            vatNumber = p.getProperty("csr.organization.identifier"),
            solutionName = parts[0],
            model = parts[1],
            serialNumber = parts[2],
            invoiceType = p.getProperty("csr.invoice.type"),
            registeredAddress = p.getProperty("csr.location.address"),
            businessCategory = p.getProperty("csr.industry.business.category"),
        )
    }

    private fun assertMatchesSdk(sdkPem: String, environment: Environment) {
        val sdk = parse(sdkPem)
        val ours = parse(CsrGenerator.generate(sdkConfig(), environment).csrPem)
        assertContentEquals(sdk.subject.encoded, ours.subject.encoded)
        assertContentEquals(
            sdk.getAttributes(PKCSObjectIdentifiers.pkcs_9_at_extensionRequest).single().encoded,
            ours.getAttributes(PKCSObjectIdentifiers.pkcs_9_at_extensionRequest).single().encoded,
        )
        assertEquals(sdk.signatureAlgorithm, ours.signatureAlgorithm)
        assertEquals(sdk.subjectPublicKeyInfo.algorithm, ours.subjectPublicKeyInfo.algorithm)
    }

    @Test
    fun productionCsrMatchesSdkAttributeEncodings() = assertMatchesSdk(Golden.text("golden/sdk-prod.csr"), Environment.PRODUCTION)

    @Test
    fun sandboxCsrMatchesSdkNonProdAttributeEncodings() = assertMatchesSdk(Golden.text("golden/sdk-nonprod.csr"), Environment.SANDBOX)
}
