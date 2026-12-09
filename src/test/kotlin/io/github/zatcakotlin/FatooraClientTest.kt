package io.github.zatcakotlin

import com.sun.net.httpserver.HttpServer
import io.github.zatcakotlin.api.Credentials
import io.github.zatcakotlin.api.Environment
import io.github.zatcakotlin.api.FatooraClient
import io.github.zatcakotlin.api.FatooraException
import io.github.zatcakotlin.api.InvoiceSubmission
import java.net.InetSocketAddress
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FatooraClientTest {
    private class Captured(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private var captured: Captured? = null
    private var status = 200
    private var response = "{}"

    init {
        server.createContext("/") { ex ->
            val h = ex.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }
            captured = Captured(ex.requestMethod, ex.requestURI.path, h, String(ex.requestBody.readAllBytes(), Charsets.UTF_8))
            val bytes = response.toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(status, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        server.start()
    }

    @AfterTest
    fun stop() = server.stop(0)

    private val client get() = FatooraClient("http://127.0.0.1:${server.address.port}/e-invoicing/developer-portal/", "ar")
    private val creds = Credentials("TOKEN", "SECRET")
    private val basic = "Basic " + Base64.getEncoder().encodeToString("TOKEN:SECRET".toByteArray())
    private val submission = InvoiceSubmission("HASH=", "uuid-1", "<Invoice/>".toByteArray())

    private fun commonHeaders(c: Captured) {
        assertEquals("V2", c.headers["accept-version"])
        assertEquals("ar", c.headers["accept-language"])
        assertEquals("application/json", c.headers["content-type"])
    }

    @Test
    fun environmentUrls() {
        assertEquals("https://gw-fatoora.zatca.gov.sa/e-invoicing/developer-portal", Environment.SANDBOX.baseUrl)
        assertEquals("https://gw-fatoora.zatca.gov.sa/e-invoicing/simulation", Environment.SIMULATION.baseUrl)
        assertEquals("https://gw-fatoora.zatca.gov.sa/e-invoicing/core", Environment.PRODUCTION.baseUrl)
    }

    @Test
    fun complianceCsid() {
        response = """{"requestID":1234567890123,"tokenType":"http://www.zatca.gov.sa/","dispositionMessage":"ISSUED","binarySecurityToken":"TOKEN","secret":"SECRET","errors":null}"""
        val r = client.requestComplianceCsid("Q1NS", "123456")
        val c = captured!!
        assertEquals("POST", c.method)
        assertEquals("/e-invoicing/developer-portal/compliance", c.path)
        assertEquals("123456", c.headers["otp"])
        assertNull(c.headers["authorization"])
        commonHeaders(c)
        assertEquals("""{"csr":"Q1NS"}""", c.body)
        assertEquals("1234567890123", r.requestId)
        assertEquals("ISSUED", r.dispositionMessage)
        assertEquals(creds, r.credentials())
    }

    @Test
    fun complianceInvoiceWithWarnings() {
        response = """{"validationResults":{"infoMessages":[{"type":"INFO","code":"XSD_ZATCA_VALID","category":"XSD validation","message":"Complied","status":"PASS"}],"warningMessages":[{"type":"WARNING","code":"BR-KSA-99","category":"KSA","message":"careful","status":"WARNING"}],"errorMessages":[],"status":"WARNING"},"reportingStatus":"REPORTED","clearanceStatus":null,"qrSellerStatus":"NOT_REPORTED","qrBuyerStatus":"NOT_REPORTED"}"""
        status = 202
        val r = client.checkComplianceInvoice(creds, submission)
        val c = captured!!
        assertEquals("/e-invoicing/developer-portal/compliance/invoices", c.path)
        assertEquals(basic, c.headers["authorization"])
        commonHeaders(c)
        val expectedInvoice = Base64.getEncoder().encodeToString("<Invoice/>".toByteArray())
        assertEquals("""{"invoiceHash":"HASH=","uuid":"uuid-1","invoice":"$expectedInvoice"}""", c.body)
        assertEquals("WARNING", r.validationResults!!.status)
        assertEquals("BR-KSA-99", r.validationResults!!.warningMessages.single().code)
        assertEquals("XSD_ZATCA_VALID", r.validationResults!!.infoMessages.single().code)
        assertTrue(r.validationResults!!.errorMessages.isEmpty())
        assertEquals("REPORTED", r.reportingStatus)
        assertNull(r.clearanceStatus)
    }

    @Test
    fun complianceInvoiceReadsGatewayQrStatusSpelling() {
        response = """{"validationResults":{"infoMessages":[],"warningMessages":[],"errorMessages":[],"status":"PASS"},"reportingStatus":null,"clearanceStatus":"CLEARED","qrSellertStatus":"SELLER_OK","qrBuyertStatus":"BUYER_OK"}"""
        status = 202
        val r = client.checkComplianceInvoice(creds, submission)
        assertEquals("SELLER_OK", r.qrSellerStatus)
        assertEquals("BUYER_OK", r.qrBuyerStatus)
    }

    @Test
    fun productionCsid() {
        response = """{"requestID":99,"tokenType":"t","dispositionMessage":"ISSUED","binarySecurityToken":"PT","secret":"PS"}"""
        val r = client.requestProductionCsid(creds, "1234")
        val c = captured!!
        assertEquals("POST", c.method)
        assertEquals("/e-invoicing/developer-portal/production/csids", c.path)
        assertEquals(basic, c.headers["authorization"])
        assertEquals("""{"compliance_request_id":"1234"}""", c.body)
        assertEquals(Credentials("PT", "PS"), r.credentials())
    }

    @Test
    fun renewalUsesPatchWithOtp() {
        response = """{"requestID":100,"dispositionMessage":"ISSUED","binarySecurityToken":"NT","secret":"NS"}"""
        val r = client.renewProductionCsid(creds, "Q1NS", "654321")
        val c = captured!!
        assertEquals("PATCH", c.method)
        assertEquals("/e-invoicing/developer-portal/production/csids", c.path)
        assertEquals("654321", c.headers["otp"])
        assertEquals(basic, c.headers["authorization"])
        assertEquals("""{"csr":"Q1NS"}""", c.body)
        assertEquals("NT", r.binarySecurityToken)
    }

    @Test
    fun reporting() {
        response = """{"validationResults":{"infoMessages":[],"warningMessages":[],"errorMessages":[],"status":"PASS"},"reportingStatus":"REPORTED"}"""
        val r = client.reportInvoice(creds, submission)
        val c = captured!!
        assertEquals("/e-invoicing/developer-portal/invoices/reporting/single", c.path)
        assertEquals("0", c.headers["clearance-status"])
        assertEquals(basic, c.headers["authorization"])
        commonHeaders(c)
        assertEquals(200, r.httpStatus)
        assertEquals("REPORTED", r.reportingStatus)
        assertEquals("PASS", r.validationResults!!.status)
    }

    @Test
    fun clearance() {
        val cleared = Base64.getEncoder().encodeToString("<Invoice>cleared</Invoice>".toByteArray())
        response = """{"validationResults":{"infoMessages":[],"warningMessages":[],"errorMessages":[],"status":"PASS"},"clearanceStatus":"CLEARED","clearedInvoice":"$cleared"}"""
        val r = client.clearInvoice(creds, submission)
        val c = captured!!
        assertEquals("/e-invoicing/developer-portal/invoices/clearance/single", c.path)
        assertEquals("1", c.headers["clearance-status"])
        assertEquals("CLEARED", r.clearanceStatus)
        assertEquals("<Invoice>cleared</Invoice>", String(r.clearedInvoiceXml()!!))
    }

    @Test
    fun badRequestWithValidationErrors() {
        status = 400
        response = """{"validationResults":{"infoMessages":[],"warningMessages":[],"errorMessages":[{"type":"ERROR","code":"BR-KSA-12","category":"KSA","message":"bad seller","status":"ERROR"}],"status":"ERROR"}}"""
        val e = assertFailsWith<FatooraException.BadRequest> { client.reportInvoice(creds, submission) }
        assertEquals(400, e.httpStatus)
        assertEquals("BR-KSA-12", e.validationResults!!.errorMessages.single().code)
        assertTrue(e.message!!.contains("bad seller"))
    }

    @Test
    fun badRequestWithCodeAndMessage() {
        status = 400
        response = """{"category":"Invalid-Request","code":"Invalid-CSR","message":"CSR is invalid"}"""
        val e = assertFailsWith<FatooraException.BadRequest> { client.requestComplianceCsid("x", "1") }
        assertEquals("Invalid-CSR", e.errors.single().code)
        assertEquals("CSR is invalid", e.errors.single().message)
    }

    @Test
    fun unauthorized() {
        status = 401
        response = """{"category":"Authentication","code":"Invalid-Auth","message":"nope"}"""
        assertFailsWith<FatooraException.Unauthorized> { client.clearInvoice(creds, submission) }
    }

    @Test
    fun notAcceptable() {
        status = 406
        response = """{"category":"Header","code":"Invalid-Version","message":"version"}"""
        assertFailsWith<FatooraException.NotAcceptable> { client.clearInvoice(creds, submission) }
    }

    @Test
    fun conflict() {
        status = 409
        response = """{"category":"Duplicate","code":"Duplicate-Invoice","message":"already reported"}"""
        val e = assertFailsWith<FatooraException.Conflict> { client.reportInvoice(creds, submission) }
        assertEquals("Duplicate-Invoice", e.errors.single().code)
    }

    @Test
    fun serverErrorAndNonJsonBody() {
        status = 500
        response = "<html>oops</html>"
        val e = assertFailsWith<FatooraException.ServerError> { client.reportInvoice(creds, submission) }
        assertEquals(500, e.httpStatus)
        assertTrue(e.message!!.contains("oops"))
    }

    @Test
    fun jsonEscapingInBody() {
        response = """{"requestID":1,"binarySecurityToken":"a","secret":"b"}"""
        client.requestComplianceCsid("line\n\"q\"\\", "1")
        assertEquals("""{"csr":"line\n\"q\"\\"}""", captured!!.body)
    }
}
