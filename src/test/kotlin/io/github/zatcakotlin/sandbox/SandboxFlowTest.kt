package io.github.zatcakotlin.sandbox

import io.github.zatcakotlin.Golden
import io.github.zatcakotlin.api.ComplianceCheckResponse
import io.github.zatcakotlin.api.Credentials
import io.github.zatcakotlin.api.Environment
import io.github.zatcakotlin.api.FatooraClient
import io.github.zatcakotlin.api.FatooraException
import io.github.zatcakotlin.api.InvoiceSubmission
import io.github.zatcakotlin.api.ValidationResults
import io.github.zatcakotlin.csr.CsrConfig
import io.github.zatcakotlin.csr.CsrGenerator
import io.github.zatcakotlin.hash.InvoiceHash
import io.github.zatcakotlin.qr.QrLayout
import io.github.zatcakotlin.qr.QrTlv
import io.github.zatcakotlin.sign.InvoiceSigner
import io.github.zatcakotlin.sign.Secp256k1
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File
import java.net.Authenticator
import java.net.CookieHandler
import java.net.ProxySelector
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLParameters

@Tag("sandbox")
class SandboxFlowTest {
    private val outDir = File(System.getProperty("zatca.sandbox.out") ?: "build/sandbox").also { File(it, "responses").mkdirs() }
    private val responsesDir = File(outDir, "responses")
    private val summary = File(outDir, "summary.txt").also { it.writeText("") }
    private val otp = System.getProperty("zatca.sandbox.otp") ?: "123456"
    private val recorder = RecordingClient(HttpClient.newHttpClient(), responsesDir)
    private val client = FatooraClient(Environment.SANDBOX, httpClient = recorder)

    private fun log(line: String) {
        summary.appendText(line + "\n")
        println(line)
    }

    private fun describe(r: ValidationResults?): String {
        if (r == null) return "validationResults=null"
        fun f(kind: String, l: List<io.github.zatcakotlin.api.ValidationMessage>) =
            l.joinToString(" ; ") { "$kind ${it.code}/${it.category}/${it.status}: ${it.message}" }
        return listOf("status=${r.status}", f("INFO", r.infoMessages), f("WARN", r.warningMessages), f("ERR", r.errorMessages))
            .filter { it.isNotBlank() }.joinToString(" | ")
    }

    private fun <T> attempt(step: String, block: () -> T): T? =
        try {
            block()
        } catch (e: FatooraException) {
            log("$step -> HTTP ${e.httpStatus} ${e::class.simpleName} errors=${e.errors} validation=${describe(e.validationResults)}")
            null
        } catch (e: Exception) {
            log("$step -> EXCEPTION ${e::class.simpleName}: ${e.message}")
            null
        }

    private fun certFromToken(token: String) =
        Secp256k1.certificateFromDer(derFromToken(token))

    private fun derFromToken(token: String): ByteArray {
        val first = Base64.getMimeDecoder().decode(token)
        if (first.isNotEmpty() && first[0] == 0x30.toByte()) return first
        val text = String(first, Charsets.UTF_8)
            .replace("-----BEGIN CERTIFICATE-----", "")
            .replace("-----END CERTIFICATE-----", "")
            .filterNot { it.isWhitespace() }
        return Base64.getDecoder().decode(text)
    }

    private enum class Kind(val label: String, val code: String, val typeName: String, val standard: Boolean, val note: Boolean) {
        STD_INV("standard-invoice", "388", "0100000", true, false),
        SIM_INV("simplified-invoice", "388", "0200000", false, false),
        STD_CN("standard-credit-note", "381", "0100000", true, true),
        SIM_CN("simplified-credit-note", "381", "0200000", false, true),
        STD_DN("standard-debit-note", "383", "0100000", true, true),
        SIM_DN("simplified-debit-note", "383", "0200000", false, true),
    }

    private fun build(kind: Kind, counter: Int, pih: String, now: Instant): Pair<ByteArray, String> {
        var xml = String(Golden.bytes(if (kind.standard) "invoices/standard.xml" else "invoices/simplified.xml"), Charsets.UTF_8)
        val uuid = UUID.randomUUID().toString()
        val date = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC).format(now)
        val time = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC).format(now)
        fun sub(regex: String, replacement: (MatchResult) -> String) {
            val pattern = Regex(regex)
            require(pattern.containsMatchIn(xml)) { "template substitution failed: $regex" }
            xml = pattern.replace(xml) { m -> replacement(m) }
        }
        fun sub(regex: String, replacement: String) = sub(regex) { replacement }
        sub("<cbc:ID>SME\\d+</cbc:ID>", "<cbc:ID>SME${"%05d".format(counter)}</cbc:ID>")
        sub("<cbc:UUID>[0-9a-f-]{36}</cbc:UUID>", "<cbc:UUID>$uuid</cbc:UUID>")
        sub("<cbc:IssueDate>[^<]+</cbc:IssueDate>", "<cbc:IssueDate>$date</cbc:IssueDate>")
        sub("<cbc:IssueTime>[^<]+</cbc:IssueTime>", "<cbc:IssueTime>$time</cbc:IssueTime>")
        sub("<cbc:InvoiceTypeCode name=\"\\d+\">388</cbc:InvoiceTypeCode>", "<cbc:InvoiceTypeCode name=\"${kind.typeName}\">${kind.code}</cbc:InvoiceTypeCode>")
        sub("<cbc:UUID>1</cbc:UUID>", "<cbc:UUID>$counter</cbc:UUID>")
        sub("(<cbc:EmbeddedDocumentBinaryObject mimeCode=\"text/plain\">)[^<]+(</cbc:EmbeddedDocumentBinaryObject>)") { m -> m.groupValues[1] + pih + m.groupValues[2] }
        if (kind.standard) {
            sub("<cbc:ActualDeliveryDate>[^<]+</cbc:ActualDeliveryDate>", "<cbc:ActualDeliveryDate>$date</cbc:ActualDeliveryDate>")
            sub("<cbc:LatestDeliveryDate>[^<]+</cbc:LatestDeliveryDate>", "<cbc:LatestDeliveryDate>$date</cbc:LatestDeliveryDate>")
        }
        if (kind.note) {
            sub("(\\s*)<cac:AdditionalDocumentReference>\\s*<cbc:ID>ICV</cbc:ID>") { m ->
                val ws = m.groupValues[1]
                ws + "<cac:BillingReference>" + ws + "    <cac:InvoiceDocumentReference>" + ws + "        <cbc:ID>SME00001</cbc:ID>" +
                    ws + "    </cac:InvoiceDocumentReference>" + ws + "</cac:BillingReference>" + m.value
            }
            sub("<cbc:PaymentMeansCode>10</cbc:PaymentMeansCode>") { m ->
                m.value + "\n        <cbc:InstructionNote>Correction of test invoice</cbc:InstructionNote>"
            }
        }
        return xml.toByteArray(Charsets.UTF_8) to uuid
    }

    @Test
    fun sandboxFlow() {
        val now = Instant.now().minusSeconds(120)
        val config = CsrConfig(
            commonName = "TST-Sandbox-Test",
            organizationName = "Test Organization",
            organizationUnitName = "Test Branch",
            vatNumber = "399999999900003",
            solutionName = "TestSolution",
            model = "TestModel",
            serialNumber = UUID.randomUUID().toString(),
            invoiceType = "1100",
            registeredAddress = "Test Street Riyadh",
            businessCategory = "Testing",
        )
        val csr = CsrGenerator.generate(config, Environment.SANDBOX)
        File(outDir, "csr.pem").writeText(csr.csrPem)
        val compliance = attempt("1-compliance-csid") { client.requestComplianceCsid(csr.csrBase64, otp) }
        if (compliance == null) {
            log("STOPPED: no compliance CSID")
            return
        }
        log("1-compliance-csid -> requestId=${compliance.requestId} tokenType=${compliance.tokenType} disposition=${compliance.dispositionMessage} errors=${compliance.errors}")
        val complianceCreds = compliance.credentials()
        val complianceCert = certFromToken(complianceCreds.binarySecurityToken)
        val keyMatch = complianceCert.publicKey.encoded.contentEquals(csr.keyPair.public.encoded)
        log("1-compliance-cert subject=${complianceCert.subjectX500Principal} issuer=${complianceCert.issuerX500Principal} publicKeyMatchesOurKey=$keyMatch sigAlg=${complianceCert.sigAlgName}")

        var pih = "NWZlY2ViNjZmZmM4NmYzOGQ5NTI3ODZjNmQ2OTZjNzljMmRiYzIzOWRkNGU5MWI0NjcyOWQ3M2EyN2ZiNTdlOQ=="
        var counter = 1
        val signedByKind = mutableMapOf<Kind, Pair<ByteArray, String>>()
        for (kind in Kind.values()) {
            val (xml, uuid) = build(kind, counter, pih, now.plusSeconds(counter.toLong()))
            val signed = InvoiceSigner.sign(xml, csr.keyPair.private, complianceCert, now.plusSeconds(counter.toLong()), QrLayout.STANDARD)
            val signedBytes = signed.xml.toByteArray(Charsets.UTF_8)
            File(responsesDir, "compliance-${kind.label}.signed.xml").writeBytes(signedBytes)
            File(responsesDir, "compliance-${kind.label}.qr.txt").writeText(signed.qr + "\n" + signed.qr.length + " chars\n")
            val hash = Base64.getEncoder().encodeToString(signed.invoiceHash)
            val result: ComplianceCheckResponse? = attempt("2-compliance-check-${kind.label}") {
                client.checkComplianceInvoice(complianceCreds, InvoiceSubmission(hash, uuid, signedBytes))
            }
            if (result != null) {
                log("2-compliance-check-${kind.label} -> reporting=${result.reportingStatus} clearance=${result.clearanceStatus} qrSeller=${result.qrSellerStatus} qrBuyer=${result.qrBuyerStatus} ${describe(result.validationResults)}")
            }
            pih = hash
            counter++
        }

        run {
            val (xml, uuid) = build(Kind.SIM_INV, counter, pih, now.plusSeconds(counter.toLong()))
            val signed = InvoiceSigner.sign(xml, csr.keyPair.private, complianceCert, now.plusSeconds(counter.toLong()), QrLayout.SDK_3_0_8)
            val signedBytes = signed.xml.toByteArray(Charsets.UTF_8)
            File(responsesDir, "compliance-simplified-invoice-sdk-layout.signed.xml").writeBytes(signedBytes)
            File(responsesDir, "compliance-simplified-invoice-sdk-layout.qr.txt").writeText(signed.qr + "\n" + signed.qr.length + " chars\n")
            val hash = Base64.getEncoder().encodeToString(signed.invoiceHash)
            val result = attempt("2f-compliance-check-simplified-SDK_3_0_8") {
                client.checkComplianceInvoice(complianceCreds, InvoiceSubmission(hash, uuid, signedBytes))
            }
            if (result != null) {
                log("2f-compliance-check-simplified-SDK_3_0_8 -> reporting=${result.reportingStatus} clearance=${result.clearanceStatus} ${describe(result.validationResults)}")
            }
            pih = hash
            counter++
        }

        run {
            val (xml, uuid) = build(Kind.SIM_INV, counter, pih, now.plusSeconds(counter.toLong()))
            val foreign = Secp256k1.generateKeyPair()
            val signed = InvoiceSigner.sign(xml, foreign.private, complianceCert, now.plusSeconds(counter.toLong()), QrLayout.STANDARD)
            val bytes = signed.xml.toByteArray(Charsets.UTF_8)
            val hash = Base64.getEncoder().encodeToString(signed.invoiceHash)
            val result = attempt("2g-probe-signed-with-foreign-key") { client.checkComplianceInvoice(complianceCreds, InvoiceSubmission(hash, uuid, bytes)) }
            if (result != null) log("2g-probe-signed-with-foreign-key -> reporting=${result.reportingStatus} ${describe(result.validationResults)}")
            val wrongHash = Base64.getEncoder().encodeToString(ByteArray(32))
            val result2 = attempt("2h-probe-wrong-invoiceHash-field") { client.checkComplianceInvoice(complianceCreds, InvoiceSubmission(wrongHash, uuid, bytes)) }
            if (result2 != null) log("2h-probe-wrong-invoiceHash-field -> reporting=${result2.reportingStatus} ${describe(result2.validationResults)}")
        }

        val production = attempt("3-production-csid") { client.requestProductionCsid(complianceCreds, requireNotNull(compliance.requestId)) }
        if (production == null) {
            log("STOPPED: no production CSID")
            return
        }
        log("3-production-csid -> requestId=${production.requestId} tokenType=${production.tokenType} disposition=${production.dispositionMessage} errors=${production.errors}")
        val prodCreds: Credentials = production.credentials()
        val prodCert = certFromToken(prodCreds.binarySecurityToken)
        log("3-production-cert subject=${prodCert.subjectX500Principal} issuer=${prodCert.issuerX500Principal} samePublicKeyAsCompliance=${prodCert.publicKey.encoded.contentEquals(complianceCert.publicKey.encoded)} publicKeyMatchesOurKey=${prodCert.publicKey.encoded.contentEquals(csr.keyPair.public.encoded)}")

        val (simXml, simUuid) = build(Kind.SIM_INV, counter, pih, now.plusSeconds(counter.toLong()))
        val simSigned = InvoiceSigner.sign(simXml, csr.keyPair.private, prodCert, now.plusSeconds(counter.toLong()), QrLayout.STANDARD)
        val simHash = Base64.getEncoder().encodeToString(simSigned.invoiceHash)
        File(responsesDir, "production-simplified-invoice.signed.xml").writeText(simSigned.xml)
        val reported = attempt("4-report-simplified") {
            client.reportInvoice(prodCreds, InvoiceSubmission(simHash, simUuid, simSigned.xml.toByteArray(Charsets.UTF_8)))
        }
        if (reported != null) log("4-report-simplified -> HTTP ${reported.httpStatus} reporting=${reported.reportingStatus} ${describe(reported.validationResults)}")
        pih = simHash
        counter++

        val (stdXml, stdUuid) = build(Kind.STD_INV, counter, pih, now.plusSeconds(counter.toLong()))
        val stdSigned = InvoiceSigner.sign(stdXml, csr.keyPair.private, prodCert, now.plusSeconds(counter.toLong()), QrLayout.STANDARD)
        val stdHash = Base64.getEncoder().encodeToString(stdSigned.invoiceHash)
        File(responsesDir, "production-standard-invoice.signed.xml").writeText(stdSigned.xml)
        val cleared = attempt("5-clear-standard") {
            client.clearInvoice(prodCreds, InvoiceSubmission(stdHash, stdUuid, stdSigned.xml.toByteArray(Charsets.UTF_8)))
        }
        if (cleared != null) {
            log("5-clear-standard -> HTTP ${cleared.httpStatus} clearance=${cleared.clearanceStatus} ${describe(cleared.validationResults)}")
            val xml = cleared.clearedInvoiceXml()
            if (xml == null) {
                log("5e-cleared-invoice -> not returned")
            } else {
                File(responsesDir, "production-standard-invoice.cleared.xml").writeBytes(xml)
                val qr = extractQr(xml)
                if (qr == null) {
                    log("5e-cleared-invoice -> no QR node")
                } else {
                    File(responsesDir, "cleared-qr.txt").writeText(qr)
                    log("5e-cleared-qr -> ${describeQr(qr)}")
                    log("5e-submitted-qr (our STANDARD) -> ${describeQr(stdSigned.qr)}")
                }
            }
        }
    }

    private fun extractQr(xml: ByteArray): String? {
        val doc = Golden.parse(xml)
        for (ref in Golden.elements(doc, Golden.CAC, "AdditionalDocumentReference")) {
            val id = Golden.elements(doc, Golden.CBC, "ID").firstOrNull { it.parentNode === ref }?.textContent?.trim()
            if (id == "QR") {
                return ref.getElementsByTagNameNS(Golden.CBC, "EmbeddedDocumentBinaryObject").item(0)?.textContent?.filterNot { it.isWhitespace() }
            }
        }
        return null
    }

    private fun describeQr(base64: String): String {
        val bytes = Base64.getDecoder().decode(base64)
        val fields = QrTlv.decodeFields(bytes)
        val parts = fields.entries.joinToString(", ") { (tag, v) ->
            val textual = v.all { it in 0x20..0x7e }
            val kind = when {
                tag in 1..5 -> "text"
                textual && runCatching { Base64.getDecoder().decode(v) }.isSuccess -> "base64-text"
                else -> "binary"
            }
            "tag$tag=${v.size}B/$kind"
        }
        return "base64Chars=${base64.length} bytes=${bytes.size} [$parts]"
    }
}

private class RecordingClient(private val delegate: HttpClient, private val dir: File) : HttpClient() {
    private var counter = 0

    override fun cookieHandler(): Optional<CookieHandler> = delegate.cookieHandler()
    override fun connectTimeout(): Optional<Duration> = delegate.connectTimeout()
    override fun followRedirects(): Redirect = delegate.followRedirects()
    override fun proxy(): Optional<ProxySelector> = delegate.proxy()
    override fun sslContext(): SSLContext = delegate.sslContext()
    override fun sslParameters(): SSLParameters = delegate.sslParameters()
    override fun authenticator(): Optional<Authenticator> = delegate.authenticator()
    override fun version(): Version = delegate.version()
    override fun executor(): Optional<Executor> = delegate.executor()

    override fun <T> send(request: HttpRequest, handler: HttpResponse.BodyHandler<T>): HttpResponse<T> {
        val response = delegate.send(request, handler)
        val n = "%02d".format(++counter)
        val path = request.uri().path.substringAfter("developer-portal").trim('/').replace('/', '_')
        val body = response.body()?.toString().orEmpty()
        File(dir, "$n-${request.method()}-$path-${response.statusCode()}.json").writeText(redact(body))
        return response
    }

    override fun <T> sendAsync(request: HttpRequest, handler: HttpResponse.BodyHandler<T>): CompletableFuture<HttpResponse<T>> =
        delegate.sendAsync(request, handler)

    override fun <T> sendAsync(
        request: HttpRequest,
        handler: HttpResponse.BodyHandler<T>,
        pushPromiseHandler: HttpResponse.PushPromiseHandler<T>?,
    ): CompletableFuture<HttpResponse<T>> = delegate.sendAsync(request, handler, pushPromiseHandler)

    private fun redact(body: String) =
        body.replace(Regex("\"(binarySecurityToken|secret)\"\\s*:\\s*\"[^\"]*\""), "\"$1\":\"<redacted>\"")
}
