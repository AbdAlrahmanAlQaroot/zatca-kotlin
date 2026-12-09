package io.github.zatcakotlin.spring

import io.github.zatcakotlin.api.Environment
import io.github.zatcakotlin.api.FatooraClient
import io.github.zatcakotlin.qr.QrLayout
import io.github.zatcakotlin.qr.QrTlv
import io.github.zatcakotlin.sign.Secp256k1
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openssl.jcajce.JcaPEMWriter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.io.StringWriter
import java.math.BigInteger
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.Base64
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ZatcaAutoConfigurationTest {
    private val runner = ApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(ZatcaAutoConfiguration::class.java))

    private val dir: Path = Files.createTempDirectory("zatca-starter")
    private val keyPair = Secp256k1.generateKeyPair()
    private val bc = BouncyCastleProvider()
    private val certificate = X500Name("CN=test").let { name ->
        val holder = JcaX509v3CertificateBuilder(name, BigInteger.ONE, Date(0), Date(4102444800000L), name, keyPair.public)
            .build(JcaContentSignerBuilder("SHA256withECDSA").setProvider(bc).build(keyPair.private))
        JcaX509CertificateConverter().setProvider(bc).getCertificate(holder)
    }

    private fun pem(obj: Any): String = StringWriter().also { w -> JcaPEMWriter(w).use { it.writeObject(obj) } }.toString()

    private fun write(name: String, content: String): String = dir.resolve(name).also { Files.writeString(it, content) }.toUri().toString()

    private fun signingProps(key: String, cert: String) = arrayOf(
        "zatca.signing.private-key-location=$key",
        "zatca.signing.certificate-location=$cert",
    )

    @Test
    fun clientPresentWithDefaultsAndNoSigner() {
        runner.run { ctx ->
            assertNotNull(ctx.getBean(FatooraClient::class.java))
            assertTrue(ctx.getBeansOfType(ZatcaInvoiceSigner::class.java).isEmpty())
            val props = ctx.getBean(ZatcaProperties::class.java)
            assertEquals(Environment.SANDBOX, props.environment)
            assertEquals("en", props.language)
            assertNull(props.complianceCredentials())
        }
    }

    @Test
    fun signerAbsentWhenOnlyOneLocationConfigured() {
        val key = write("only.key", pem(keyPair.private))
        runner.withPropertyValues("zatca.signing.private-key-location=$key").run { ctx ->
            assertTrue(ctx.getBeansOfType(ZatcaInvoiceSigner::class.java).isEmpty())
        }
    }

    @Test
    fun signerBuiltFromPemFiles() {
        val key = write("k.pem", pem(keyPair.private))
        val cert = write("c.pem", pem(certificate))
        runner.withPropertyValues(*signingProps(key, cert)).run { ctx ->
            val signer = ctx.getBean(ZatcaInvoiceSigner::class.java)
            assertEquals(certificate, signer.certificate)
            val xml = """<Invoice xmlns="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"
                xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
                xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
                <cbc:ID>1</cbc:ID><cbc:IssueDate>2023-01-01</cbc:IssueDate><cbc:IssueTime>10:00:00</cbc:IssueTime>
                <cac:AccountingSupplierParty><cac:Party><cac:PartyLegalEntity><cbc:RegistrationName>Co</cbc:RegistrationName></cac:PartyLegalEntity>
                <cac:PartyTaxScheme><cbc:CompanyID>300000000000003</cbc:CompanyID></cac:PartyTaxScheme></cac:Party></cac:AccountingSupplierParty>
                <cac:TaxTotal><cbc:TaxAmount currencyID="SAR">15.00</cbc:TaxAmount></cac:TaxTotal>
                <cac:LegalMonetaryTotal><cbc:TaxInclusiveAmount currencyID="SAR">115.00</cbc:TaxInclusiveAmount></cac:LegalMonetaryTotal>
                </Invoice>"""
            val signed = signer.sign(xml.toByteArray())
            assertTrue(signed.xml.contains("SignatureValue"))
        }
    }

    @Test
    fun signerAcceptsBareBase64Material() {
        val key = write("k.b64", Base64.getEncoder().encodeToString(keyPair.private.encoded))
        val certBody = Base64.getEncoder().encodeToString(certificate.encoded)
        val cert = write("c.b64", Base64.getEncoder().encodeToString(certBody.toByteArray()))
        runner.withPropertyValues(*signingProps(key, cert)).run { ctx ->
            assertEquals(certificate, ctx.getBean(ZatcaInvoiceSigner::class.java).certificate)
        }
    }

    @Test
    fun bindsProperties() {
        runner.withPropertyValues(
            "zatca.environment=production",
            "zatca.language=ar",
            "zatca.base-url=http://localhost:9",
            "zatca.connect-timeout=3s",
            "zatca.timeout=2m",
            "zatca.credentials.compliance.binary-security-token=tok",
            "zatca.credentials.compliance.secret=sec",
            "zatca.credentials.production.binary-security-token=ptok",
        ).run { ctx ->
            val props = ctx.getBean(ZatcaProperties::class.java)
            assertEquals(Environment.PRODUCTION, props.environment)
            assertEquals("ar", props.language)
            assertEquals("http://localhost:9", props.baseUrl)
            assertEquals(Duration.ofSeconds(3), props.connectTimeout)
            assertEquals(Duration.ofMinutes(2), props.timeout)
            assertEquals("tok", props.complianceCredentials()?.binarySecurityToken)
            assertEquals("sec", props.complianceCredentials()?.secret)
            assertNull(props.productionCredentials())
        }
    }

    @Test
    fun qrLayoutPropertyDefaultsToStandardAndIsApplied() {
        val key = write("k.pem", pem(keyPair.private))
        val cert = write("c.pem", pem(certificate))
        val xml = """<Invoice xmlns="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"
            xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
            xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
            <cbc:ID>1</cbc:ID><cbc:IssueDate>2023-01-01</cbc:IssueDate><cbc:IssueTime>10:00:00</cbc:IssueTime>
            <cac:AccountingSupplierParty><cac:Party><cac:PartyLegalEntity><cbc:RegistrationName>Co</cbc:RegistrationName></cac:PartyLegalEntity>
            <cac:PartyTaxScheme><cbc:CompanyID>300000000000003</cbc:CompanyID></cac:PartyTaxScheme></cac:Party></cac:AccountingSupplierParty>
            <cac:TaxTotal><cbc:TaxAmount currencyID="SAR">15.00</cbc:TaxAmount></cac:TaxTotal>
            <cac:LegalMonetaryTotal><cbc:TaxInclusiveAmount currencyID="SAR">115.00</cbc:TaxInclusiveAmount></cac:LegalMonetaryTotal>
            </Invoice>"""
        runner.withPropertyValues(*signingProps(key, cert)).run { ctx ->
            assertEquals(QrLayout.STANDARD, ctx.getBean(ZatcaProperties::class.java).qrLayout)
            val fields = QrTlv.decodeFields(Base64.getDecoder().decode(ctx.getBean(ZatcaInvoiceSigner::class.java).sign(xml.toByteArray()).qr))
            assertEquals(keyPair.public.encoded.size, fields.getValue(8).size)
        }
        runner.withPropertyValues(*signingProps(key, cert), "zatca.qr-layout=sdk-3-0-8").run { ctx ->
            assertEquals(QrLayout.SDK_3_0_8, ctx.getBean(ZatcaProperties::class.java).qrLayout)
            val fields = QrTlv.decodeFields(Base64.getDecoder().decode(ctx.getBean(ZatcaInvoiceSigner::class.java).sign(xml.toByteArray()).qr))
            assertEquals(keyPair.public.encoded.size, fields.getValue(7).size)
            assertEquals(null, fields[10])
        }
    }

    @Test
    fun invalidEnvironmentFailsContext() {
        runner.withPropertyValues("zatca.environment=nowhere").run { ctx ->
            assertNotNull(ctx.startupFailure)
        }
    }

    @Test
    fun userClientWins() {
        runner.withUserConfiguration(UserClient::class.java).run { ctx ->
            assertEquals(1, ctx.getBeansOfType(FatooraClient::class.java).size)
            assertSame(UserClient.client, ctx.getBean(FatooraClient::class.java))
        }
    }

    @Test
    fun userSignerWins() {
        val key = write("k.pem", pem(keyPair.private))
        val cert = write("c.pem", pem(certificate))
        runner.withUserConfiguration(UserSigner::class.java).withPropertyValues(*signingProps(key, cert)).run { ctx ->
            assertEquals(1, ctx.getBeansOfType(ZatcaInvoiceSigner::class.java).size)
            assertSame(UserSigner.signer, ctx.getBean(ZatcaInvoiceSigner::class.java))
        }
    }

    @Configuration(proxyBeanMethods = false)
    open class UserClient {
        companion object {
            val client = FatooraClient("http://localhost:1")
        }

        @Bean
        open fun custom(): FatooraClient = client
    }

    @Configuration(proxyBeanMethods = false)
    open class UserSigner {
        companion object {
            private val pair = Secp256k1.generateKeyPair()
            val signer = ZatcaInvoiceSigner(
                pair.private,
                X500Name("CN=u").let { n ->
                    val h = JcaX509v3CertificateBuilder(n, BigInteger.TWO, Date(0), Date(4102444800000L), n, pair.public)
                        .build(JcaContentSignerBuilder("SHA256withECDSA").setProvider(BouncyCastleProvider()).build(pair.private))
                    JcaX509CertificateConverter().setProvider(BouncyCastleProvider()).getCertificate(h)
                },
            )
        }

        @Bean
        open fun custom(): ZatcaInvoiceSigner = signer
    }
}
