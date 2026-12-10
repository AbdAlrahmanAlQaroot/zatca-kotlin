package io.github.zatcakotlin.mcp

import io.github.zatcakotlin.api.InvoiceSubmission
import io.github.zatcakotlin.csr.CsrConfig
import io.github.zatcakotlin.csr.CsrGenerator
import io.github.zatcakotlin.hash.InvoiceHash
import io.github.zatcakotlin.qr.InvoiceQr
import io.github.zatcakotlin.qr.QrData
import io.github.zatcakotlin.qr.QrLayout
import io.github.zatcakotlin.qr.QrTlv
import io.github.zatcakotlin.qr.QrVerifier
import io.github.zatcakotlin.sign.InvoiceSigner
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Base64
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

class ToolDef(
    val name: String,
    val restPath: String,
    val title: String,
    val description: String,
    val schema: ToolSchema,
    val readOnly: Boolean,
    val network: Boolean,
    val handler: (JsonObject) -> JsonObject,
)

private const val CBC_NS = "urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2"
private const val CAC_NS = "urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"

class ZatcaTools(private val settings: Settings = Settings()) {
    val all: List<ToolDef> = listOf(
        generateCsr(),
        computeHash(),
        signInvoice(),
        buildQr(),
        decodeQr(),
        verifyQr(),
        complianceCsid(),
        complianceCheck(),
        productionCsid(),
        reportInvoice(),
        clearInvoice(),
    )

    private val byName = all.associateBy { it.name }
    private val byRestPath = all.associateBy { it.restPath }

    fun find(name: String): ToolDef? = byName[name]

    fun findByRestPath(path: String): ToolDef? = byRestPath[path]

    private fun generateCsr() = ToolDef(
        name = "generate_csr",
        restPath = "csr",
        title = "Generate CSR and private key",
        description = "Generates a secp256k1 key pair and a ZATCA PKCS#10 CSR from EGS configuration. The private key is returned in the result and is not stored.",
        schema = schemaOf(
            listOf(
                ENVIRONMENT_PROP,
                prop("commonName", "Certificate common name (CN)."),
                prop("organizationName", "Taxpayer organization name (O)."),
                prop("organizationUnitName", "Organization unit (OU); the branch name, or the first 10 digits of the VAT number for a head office."),
                prop("vatNumber", "15-digit VAT number starting and ending with 3."),
                prop("solutionName", "EGS solution name (part 1 of the EGS serial)."),
                prop("model", "EGS model (part 2 of the EGS serial)."),
                prop("serialNumber", "EGS unit serial number (part 3 of the EGS serial)."),
                prop("invoiceType", "Four characters of 0 or 1 selecting invoice types, default 1100."),
                prop("registeredAddress", "Registered address of the taxpayer."),
                prop("businessCategory", "Business category or industry."),
                prop("countryCode", "Country code, must be SA (default)."),
            ),
            listOf("commonName", "organizationName", "organizationUnitName", "vatNumber", "solutionName", "model", "serialNumber", "registeredAddress", "businessCategory"),
        ),
        readOnly = true,
        network = false,
    ) { input ->
        val a = Args(input)
        val environment = a.environment(settings.defaultEnvironment)
        val config = CsrConfig(
            commonName = a.required("commonName"),
            organizationName = a.required("organizationName"),
            organizationUnitName = a.required("organizationUnitName"),
            vatNumber = a.required("vatNumber"),
            solutionName = a.required("solutionName"),
            model = a.required("model"),
            serialNumber = a.required("serialNumber"),
            invoiceType = a.optional("invoiceType") ?: "1100",
            registeredAddress = a.required("registeredAddress"),
            businessCategory = a.required("businessCategory"),
            countryCode = a.optional("countryCode") ?: "SA",
        )
        val result = CsrGenerator.generate(config, environment)
        buildJsonObject {
            put("environment", environment.name.lowercase())
            put("csrPem", result.csrPem)
            put("csrBase64", result.csrBase64)
            put("privateKeyPem", result.privateKeyPem)
        }
    }

    private fun computeHash() = ToolDef(
        name = "compute_invoice_hash",
        restPath = "invoice-hash",
        title = "Compute invoice hash",
        description = "Computes the ZATCA invoice hash (BR-KSA-26 removals, C14N 1.1, SHA-256) of a UBL invoice.",
        schema = schemaOf(INVOICE_PROPS),
        readOnly = true,
        network = false,
    ) { input ->
        val digest = InvoiceHash.digest(Args(input).xml())
        buildJsonObject {
            put("invoiceHashBase64", Base64.getEncoder().encodeToString(digest))
            put("invoiceHashHex", digest.joinToString("") { "%02x".format(it) })
        }
    }

    private fun signInvoice() = ToolDef(
        name = "sign_invoice",
        restPath = "sign",
        title = "Sign invoice",
        description = "Inserts the XAdES signature and QR code into a UBL invoice using a secp256k1 private key and the ZATCA-issued certificate. Keys are used in memory only.",
        schema = schemaOf(
            INVOICE_PROPS + listOf(
                prop("privateKey", "EC private key as PEM or bare Base64 (PKCS#8 or SEC1)."),
                prop("certificate", "X.509 certificate as PEM or Base64 (the CSID binarySecurityToken is accepted)."),
                prop("signingTime", "Signing instant in ISO-8601 UTC, for example 2026-12-09T10:00:00Z. Defaults to now."),
                LAYOUT_PROP,
            ),
            listOf("privateKey", "certificate"),
        ),
        readOnly = true,
        network = false,
    ) { input ->
        val a = Args(input)
        val time = a.optional("signingTime")?.let {
            try {
                Instant.parse(it)
            } catch (e: DateTimeParseException) {
                throw ToolInputException("signingTime must be an ISO-8601 UTC instant such as 2026-12-09T10:00:00Z")
            }
        } ?: Instant.now()
        val signed = InvoiceSigner.sign(
            a.xml(),
            KeyMaterial.privateKey(a.required("privateKey")),
            KeyMaterial.certificate(a.required("certificate")),
            time,
            a.layout(),
        )
        buildJsonObject {
            put("signedXml", signed.xml)
            put("signedXmlBase64", Base64.getEncoder().encodeToString(signed.xml.toByteArray(Charsets.UTF_8)))
            put("invoiceHashBase64", Base64.getEncoder().encodeToString(signed.invoiceHash))
            put("signatureValueBase64", Base64.getEncoder().encodeToString(signed.signatureValue))
            put("qrBase64", signed.qr)
            put("qrLayout", a.layout().name)
        }
    }

    private fun buildQr() = ToolDef(
        name = "build_qr",
        restPath = "qr/build",
        title = "Build QR TLV",
        description = "Builds the Base64 TLV QR payload. Pass the five basic fields for a simplified Phase 1 style QR, or add invoiceHash, signature and publicKey (and certificateSignature for simplified invoices) for the full layout.",
        schema = schemaOf(
            listOf(
                prop("sellerName", "Seller name (tag 1)."),
                prop("vatNumber", "Seller VAT number (tag 2)."),
                prop("timestamp", "Invoice timestamp, for example 2026-12-09T10:00:00 (tag 3)."),
                prop("invoiceTotal", "Invoice total with VAT (tag 4)."),
                prop("vatTotal", "VAT total (tag 5)."),
                prop("invoiceHash", "Invoice hash as Base64 (tag 6)."),
                prop("signature", "DER ECDSA signature as Base64."),
                prop("publicKey", "Public key (SubjectPublicKeyInfo DER) as Base64."),
                prop("certificateSignature", "Certificate signature bytes as Base64 (tag 9, simplified invoices)."),
                LAYOUT_PROP,
            ),
            listOf("sellerName", "vatNumber", "timestamp", "invoiceTotal", "vatTotal"),
        ),
        readOnly = true,
        network = false,
    ) { input ->
        val a = Args(input)
        val data = QrData(
            sellerName = a.required("sellerName"),
            vatNumber = a.required("vatNumber"),
            timestamp = a.required("timestamp"),
            invoiceTotal = a.required("invoiceTotal"),
            vatTotal = a.required("vatTotal"),
            invoiceHash = a.base64("invoiceHash"),
            signature = a.base64("signature"),
            publicKey = a.base64("publicKey"),
            certificateSignature = a.base64("certificateSignature"),
        )
        buildJsonObject {
            put("qrBase64", withLayoutHint(a.layout(), "build") { QrTlv.encode(data, it) })
            put("qrLayout", a.layout().name)
        }
    }

    private fun decodeQr() = ToolDef(
        name = "decode_qr",
        restPath = "qr/decode",
        title = "Decode QR TLV",
        description = "Decodes a Base64 TLV QR payload into its fields.",
        schema = schemaOf(
            listOf(
                prop("qrBase64", "Base64 TLV QR payload."),
                LAYOUT_PROP,
            ),
            listOf("qrBase64"),
        ),
        readOnly = true,
        network = false,
    ) { input ->
        val a = Args(input)
        val qrInput = a.required("qrBase64")
        val data = withLayoutHint(a.layout(), "decode") { QrTlv.decode(qrInput, it) }
        buildJsonObject {
            put("sellerName", data.sellerName)
            put("vatNumber", data.vatNumber)
            put("timestamp", data.timestamp)
            put("invoiceTotal", data.invoiceTotal)
            put("vatTotal", data.vatTotal)
            put("invoiceHashBase64", text(data.invoiceHash?.let { Base64.getEncoder().encodeToString(it) }))
            put("signatureBase64", text(data.signature?.let { Base64.getEncoder().encodeToString(it) }))
            put("publicKeyBase64", text(data.publicKey?.let { Base64.getEncoder().encodeToString(it) }))
            put("certificateSignatureBase64", text(data.certificateSignature?.let { Base64.getEncoder().encodeToString(it) }))
            put("qrLayout", a.layout().name)
        }
    }

    private fun verifyQr() = ToolDef(
        name = "verify_qr",
        restPath = "qr/verify",
        title = "Verify QR against invoice",
        description = "Verifies the QR code of an invoice against the invoice itself: seller, VAT number, timestamp, totals, invoice hash and, for signed invoices, the signature, public key and certificate fields. Returns every check with its tag and a reason for each failure. When qrBase64 is omitted the QR is read from the invoice.",
        schema = schemaOf(
            INVOICE_PROPS + listOf(
                prop("qrBase64", "Base64 TLV QR payload to verify. Read from the invoice (cac:AdditionalDocumentReference with cbc:ID QR) when omitted."),
                LAYOUT_PROP,
            ),
            emptyList(),
        ),
        readOnly = true,
        network = false,
    ) { input ->
        val a = Args(input)
        val xml = a.xml()
        val qr = a.optional("qrBase64") ?: embeddedQr(xml)
            ?: throw ToolInputException("qrBase64 is required: the invoice has no QR in cac:AdditionalDocumentReference with cbc:ID QR")
        val verification = QrVerifier.verifyQr(qr, xml, a.layout())
        buildJsonObject {
            put("valid", verification.valid)
            put("qrLayout", a.layout().name)
            put(
                "checks",
                JsonArray(
                    verification.checks.map { c ->
                        buildJsonObject {
                            put("tag", c.tag)
                            put("name", c.name)
                            put("passed", c.passed)
                            put("reason", c.reason)
                        }
                    },
                ),
            )
            put("failureCount", verification.failures.size)
        }
    }

    private fun embeddedQr(xml: ByteArray): String? {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val root = try {
            factory.newDocumentBuilder().parse(ByteArrayInputStream(xml)).documentElement
        } catch (e: Exception) {
            throw ToolInputException("invoice XML is not well-formed")
        }
        val children = root.childNodes
        for (i in 0 until children.length) {
            val ref = children.item(i)
            if (ref.namespaceURI != CAC_NS || ref.localName != "AdditionalDocumentReference") continue
            val refChildren = ref.childNodes
            var isQr = false
            var payload: String? = null
            for (j in 0 until refChildren.length) {
                val child = refChildren.item(j)
                if (child.namespaceURI == CBC_NS && child.localName == "ID" && child.textContent.trim() == "QR") isQr = true
                if (child.namespaceURI == CAC_NS && child.localName == "Attachment") {
                    val attachment = child.childNodes
                    for (k in 0 until attachment.length) {
                        val node = attachment.item(k)
                        if (node.namespaceURI == CBC_NS && node.localName == "EmbeddedDocumentBinaryObject") payload = node.textContent.trim()
                    }
                }
            }
            if (isQr && !payload.isNullOrBlank()) return payload
        }
        return null
    }

    private fun complianceCsid() = ToolDef(
        name = "fatoora_compliance_csid",
        restPath = "fatoora/compliance-csid",
        title = "Request compliance CSID",
        description = "Submits a CSR with an OTP to the Fatoora compliance endpoint and returns the compliance CSID credentials. Nothing is stored.",
        schema = schemaOf(
            listOf(
                ENVIRONMENT_PROP,
                prop("csrBase64", "CSR as Base64 (csrBase64 from generate_csr)."),
                prop("otp", "One-time password from the Fatoora portal (123456 on the developer-portal sandbox). Falls back to ZATCA_OTP."),
            ),
            listOf("csrBase64"),
        ),
        readOnly = false,
        network = true,
    ) { input ->
        val a = Args(input)
        val response = settings.client(a).requestComplianceCsid(a.required("csrBase64"), settings.otp(a))
        csidJson(response)
    }

    private fun complianceCheck() = ToolDef(
        name = "fatoora_check_compliance_invoice",
        restPath = "fatoora/compliance-check",
        title = "Check invoice compliance",
        description = "Sends a signed invoice to the Fatoora compliance check endpoint with compliance CSID credentials.",
        schema = schemaOf(listOf(ENVIRONMENT_PROP) + CREDENTIAL_PROPS + SUBMISSION_PROPS),
        readOnly = false,
        network = true,
    ) { input ->
        val a = Args(input)
        val response = settings.client(a).checkComplianceInvoice(settings.credentials(a), submission(a))
        buildJsonObject {
            put("reportingStatus", text(response.reportingStatus))
            put("clearanceStatus", text(response.clearanceStatus))
            put("qrSellerStatus", text(response.qrSellerStatus))
            put("qrBuyerStatus", text(response.qrBuyerStatus))
            put("validationResults", validationJson(response.validationResults))
        }
    }

    private fun productionCsid() = ToolDef(
        name = "fatoora_production_csid",
        restPath = "fatoora/production-csid",
        title = "Request production CSID",
        description = "Exchanges a passed compliance request for production CSID credentials, using compliance CSID credentials.",
        schema = schemaOf(
            listOf(ENVIRONMENT_PROP) + CREDENTIAL_PROPS + prop("complianceRequestId", "requestId returned with the compliance CSID."),
            listOf("complianceRequestId"),
        ),
        readOnly = false,
        network = true,
    ) { input ->
        val a = Args(input)
        val response = settings.client(a).requestProductionCsid(settings.credentials(a), a.required("complianceRequestId"))
        csidJson(response)
    }

    private fun reportInvoice() = ToolDef(
        name = "fatoora_report_invoice",
        restPath = "fatoora/report",
        title = "Report simplified invoice",
        description = "Reports a signed simplified invoice to Fatoora with production CSID credentials.",
        schema = schemaOf(listOf(ENVIRONMENT_PROP) + CREDENTIAL_PROPS + SUBMISSION_PROPS),
        readOnly = false,
        network = true,
    ) { input ->
        val a = Args(input)
        val response = settings.client(a).reportInvoice(settings.credentials(a), submission(a))
        buildJsonObject {
            put("httpStatus", response.httpStatus)
            put("reportingStatus", text(response.reportingStatus))
            put("validationResults", validationJson(response.validationResults))
        }
    }

    private fun clearInvoice() = ToolDef(
        name = "fatoora_clear_invoice",
        restPath = "fatoora/clear",
        title = "Clear standard invoice",
        description = "Submits a standard invoice to Fatoora for clearance with production CSID credentials and returns the cleared invoice.",
        schema = schemaOf(listOf(ENVIRONMENT_PROP) + CREDENTIAL_PROPS + SUBMISSION_PROPS),
        readOnly = false,
        network = true,
    ) { input ->
        val a = Args(input)
        val response = settings.client(a).clearInvoice(settings.credentials(a), submission(a))
        buildJsonObject {
            put("httpStatus", response.httpStatus)
            put("clearanceStatus", text(response.clearanceStatus))
            put("clearedInvoiceBase64", text(response.clearedInvoice))
            put("clearedInvoiceXml", text(response.clearedInvoiceXml()?.toString(Charsets.UTF_8)))
            put("validationResults", validationJson(response.validationResults))
        }
    }

    private fun submission(a: Args): InvoiceSubmission {
        val xml = a.xml()
        val hash = a.optional("invoiceHash") ?: InvoiceHash.base64(xml)
        val uuid = a.optional("uuid") ?: invoiceUuid(xml)
        return InvoiceSubmission(hash, uuid, xml)
    }

    private fun invoiceUuid(xml: ByteArray): String {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val root = try {
            factory.newDocumentBuilder().parse(ByteArrayInputStream(xml)).documentElement
        } catch (e: Exception) {
            throw ToolInputException("invoice XML is not well-formed")
        }
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.namespaceURI == CBC_NS && node.localName == "UUID") return node.textContent.trim()
        }
        throw ToolInputException("uuid is required: the invoice has no cbc:UUID element")
    }

    private fun csidJson(r: io.github.zatcakotlin.api.CsidResponse): JsonObject = buildJsonObject {
        put("requestId", text(r.requestId))
        put("tokenType", text(r.tokenType))
        put("dispositionMessage", text(r.dispositionMessage))
        put("binarySecurityToken", text(r.binarySecurityToken))
        put("secret", text(r.secret))
        put("errors", errorsJson(r.errors))
    }
}

private fun <T> withLayoutHint(layout: QrLayout, action: String, block: (QrLayout) -> T): T =
    try {
        block(layout)
    } catch (e: IllegalArgumentException) {
        val other = QrLayout.entries.first { it != layout }
        val worksWithOther = runCatching { block(other) }.isSuccess
        val detail = e.message ?: "invalid QR payload"
        throw ToolInputException(
            if (worksWithOther) {
                "could not $action the QR with qrLayout=${layout.name} ($detail); the input matches qrLayout=${other.name}, retry with qrLayout=${other.name}"
            } else {
                "could not $action the QR with qrLayout=${layout.name} ($detail); also not valid as qrLayout=${other.name}, check the Base64 payload and the fields"
            },
        )
    }
