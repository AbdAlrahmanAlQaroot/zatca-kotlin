package io.github.zatcakotlin.mcp

import com.sun.net.httpserver.HttpServer
import io.github.zatcakotlin.mcp.Fixtures.parse
import io.github.zatcakotlin.mcp.Fixtures.str
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.net.InetSocketAddress
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RestApiTest {
    private fun rest(env: Map<String, String> = emptyMap(), block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        val settings = Settings(env)
        application { zatcaModule(Options(Mode.REST, "127.0.0.1", 0), ZatcaTools(settings), settings) }
        block()
    }

    private suspend fun ApplicationTestBuilder.post(path: String, body: JsonObject, headers: Map<String, String> = emptyMap()) =
        client.post("/api/v1/$path") {
            contentType(ContentType.Application.Json)
            headers.forEach { (k, v) -> header(k, v) }
            setBody(body.toString())
        }

    @Test
    fun healthAndToolListing() = rest {
        val health = client.get("/health")
        assertEquals(HttpStatusCode.OK, health.status)
        assertEquals("ok", parse(health.bodyAsText()).str("status"))
        val tools = parse(client.get("/api/v1/tools").bodyAsText()).getValue("tools").jsonArray
        assertEquals(11, tools.size)
    }

    @Test
    fun hashEndpointAcceptsPlainAndBase64() = rest {
        val plain = parse(post("invoice-hash", Fixtures.obj("invoiceXml" to Fixtures.invoiceXml)).bodyAsText())
        val encoded = Base64.getEncoder().encodeToString(Fixtures.invoiceXml.toByteArray())
        val b64 = parse(post("invoice-hash", Fixtures.obj("invoiceXmlBase64" to encoded)).bodyAsText())
        assertEquals(plain.str("invoiceHashBase64"), b64.str("invoiceHashBase64"))
    }

    @Test
    fun csrEndpointReturnsKeyAndCsr() = rest {
        val response = post("csr", Fixtures.obj(*Fixtures.csrInput, "environment" to "sandbox"))
        assertEquals(HttpStatusCode.OK, response.status)
        val json = parse(response.bodyAsText())
        assertTrue(json.str("csrPem").startsWith("-----BEGIN CERTIFICATE REQUEST-----"))
        assertTrue(json.str("privateKeyPem").startsWith("-----BEGIN EC PRIVATE KEY-----"))
        assertTrue(String(Base64.getDecoder().decode(json.str("csrBase64"))).startsWith("-----BEGIN CERTIFICATE REQUEST-----"))
    }

    @Test
    fun csrValidationErrorIs400() = rest {
        val response = post("csr", Fixtures.obj(*Fixtures.csrInput.map { if (it.first == "vatNumber") "vatNumber" to "123" else it }.toTypedArray()))
        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertEquals("invalid_input", parse(response.bodyAsText()).getValue("error").jsonObject.str("type"))
    }

    @Test
    fun signThenDecodeQr() = rest {
        val signed = parse(
            post(
                "sign",
                Fixtures.obj(
                    "invoiceXml" to Fixtures.invoiceXml,
                    "privateKey" to Fixtures.privateKey,
                    "certificate" to Fixtures.certificate,
                    "signingTime" to "2026-12-09T10:00:00Z",
                ),
            ).bodyAsText(),
        )
        assertTrue(signed.str("signedXml").contains("SignatureValue"))
        val hash = parse(post("invoice-hash", Fixtures.obj("invoiceXml" to signed.str("signedXml"))).bodyAsText())
        assertEquals(signed.str("invoiceHashBase64"), hash.str("invoiceHashBase64"))
        val decoded = parse(post("qr/decode", Fixtures.obj("qrBase64" to signed.str("qrBase64"))).bodyAsText())
        assertEquals(signed.str("invoiceHashBase64"), decoded.str("invoiceHashBase64"))
        assertEquals(signed.str("signatureValueBase64"), decoded.str("signatureBase64"))
        val sdk = parse(
            post(
                "sign",
                Fixtures.obj("invoiceXml" to Fixtures.invoiceXml, "privateKey" to Fixtures.privateKey, "certificate" to Fixtures.certificate, "qrLayout" to "SDK_3_0_8"),
            ).bodyAsText(),
        )
        assertEquals("SDK_3_0_8", sdk.str("qrLayout"))
    }

    @Test
    fun qrVerifyEndpoint() = rest {
        val signed = Fixtures.signed()
        val ok = post("qr/verify", Fixtures.obj("invoiceXml" to signed.xml))
        assertEquals(HttpStatusCode.OK, ok.status)
        val okJson = parse(ok.bodyAsText())
        assertEquals("true", okJson.getValue("valid").toString())
        assertEquals("0", okJson.getValue("failureCount").toString())

        val tampered = parse(post("qr/verify", Fixtures.obj("invoiceXml" to signed.xml, "qrBase64" to Fixtures.tamperedQr(signed.qr))).bodyAsText())
        assertEquals("false", tampered.getValue("valid").toString())
        val failed = tampered.getValue("checks").jsonArray.map { it.jsonObject }.filter { it.getValue("passed").toString() == "false" }
        assertTrue(failed.any { it.getValue("tag").toString() == "4" })

        val mismatch = parse(post("qr/verify", Fixtures.obj("invoiceXml" to signed.xml, "qrLayout" to "SDK_3_0_8")).bodyAsText())
        assertEquals("false", mismatch.getValue("valid").toString())
        assertEquals("SDK_3_0_8", mismatch.str("qrLayout"))
        assertTrue(mismatch.getValue("checks").jsonArray.map { it.jsonObject }.filter { it.getValue("passed").toString() == "false" }.all { it.str("reason").isNotBlank() })

        val missing = post("qr/verify", Fixtures.obj("invoiceXml" to Fixtures.invoiceXml))
        assertEquals(HttpStatusCode.BadRequest, missing.status)
        assertTrue(parse(missing.bodyAsText()).getValue("error").jsonObject.str("message").contains("qrBase64"))
    }

    @Test
    fun badRequestsAreReported() = rest {
        assertEquals(HttpStatusCode.NotFound, post("nope", JsonObject(emptyMap())).status)
        val notJson = client.post("/api/v1/invoice-hash") { setBody("not json") }
        assertEquals(HttpStatusCode.BadRequest, notJson.status)
        assertEquals(HttpStatusCode.BadRequest, post("sign", Fixtures.obj("invoiceXml" to Fixtures.invoiceXml, "privateKey" to "zzz", "certificate" to "zzz")).status)
        assertEquals(HttpStatusCode.BadRequest, post("invoice-hash", Fixtures.obj("invoiceXml" to "<a/>", "invoiceXmlBase64" to "PGEvPg==")).status)
    }

    @Test
    fun apiKeyIsEnforcedWhenConfigured() = rest(mapOf("ZATCA_MCP_API_KEY" to "k-123")) {
        val body = Fixtures.obj("invoiceXml" to Fixtures.invoiceXml)
        assertEquals(HttpStatusCode.Unauthorized, post("invoice-hash", body).status)
        assertEquals(HttpStatusCode.Unauthorized, post("invoice-hash", body, mapOf("X-Api-Key" to "wrong")).status)
        assertEquals(HttpStatusCode.OK, post("invoice-hash", body, mapOf("X-Api-Key" to "k-123")).status)
        assertEquals(HttpStatusCode.OK, client.get("/health").status)
    }

    private class Fake(val status: Int = 200, val response: String = "{}") {
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var path: String? = null
        var authorization: String? = null
        var otp: String? = null
        var body: String? = null

        init {
            server.createContext("/") { ex ->
                path = ex.requestURI.path
                authorization = ex.requestHeaders.getFirst("Authorization")
                otp = ex.requestHeaders.getFirst("OTP")
                body = String(ex.requestBody.readAllBytes())
                val bytes = response.toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(status, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        val url get() = "http://127.0.0.1:${server.address.port}/e-invoicing/developer-portal"
    }

    @Test
    fun complianceCsidUsesOtpFromEnvAndNeverEchoesInputSecrets() {
        val fake = Fake(response = """{"requestID":"1234","tokenType":"http://www.w3.org/ns/pj/fatoora","dispositionMessage":"ISSUED","binarySecurityToken":"VE9LRU4=","secret":"S3CR3T"}""")
        try {
            rest(mapOf("ZATCA_BASE_URL" to fake.url, "ZATCA_OTP" to "123456")) {
                val json = parse(post("fatoora/compliance-csid", Fixtures.obj("csrBase64" to "Q1NS")).bodyAsText())
                assertEquals("1234", json.str("requestId"))
                assertEquals("S3CR3T", json.str("secret"))
                assertEquals("123456", fake.otp)
                assertEquals("/e-invoicing/developer-portal/compliance", fake.path)
            }
        } finally {
            fake.server.stop(0)
        }
    }

    @Test
    fun invoiceEndpointsSendCredentialsFromInputOrEnv() {
        val fake = Fake(response = """{"reportingStatus":"REPORTED","validationResults":{"status":"PASS","infoMessages":[],"warningMessages":[],"errorMessages":[]}}""")
        try {
            rest(mapOf("ZATCA_BASE_URL" to fake.url, "ZATCA_BINARY_SECURITY_TOKEN" to "ENVTOKEN", "ZATCA_SECRET" to "ENVSECRET")) {
                val viaEnv = parse(post("fatoora/report", Fixtures.obj("invoiceXml" to Fixtures.invoiceXml)).bodyAsText())
                assertEquals("REPORTED", viaEnv.str("reportingStatus"))
                assertEquals("Basic " + Base64.getEncoder().encodeToString("ENVTOKEN:ENVSECRET".toByteArray()), fake.authorization)
                assertEquals("/e-invoicing/developer-portal/invoices/reporting/single", fake.path)
                val sent = parse(fake.body!!)
                assertEquals(44, sent.str("invoiceHash").length)
                assertEquals("8e6000cf-1a98-4174-b3e7-b5d5954bc10d", sent.str("uuid"))
                post("fatoora/report", Fixtures.obj("invoiceXml" to Fixtures.invoiceXml, "binarySecurityToken" to "T", "secret" to "S"))
                assertEquals("Basic " + Base64.getEncoder().encodeToString("T:S".toByteArray()), fake.authorization)
            }
        } finally {
            fake.server.stop(0)
        }
    }

    @Test
    fun missingCredentialsIs400() = rest(mapOf("ZATCA_BASE_URL" to "http://127.0.0.1:1")) {
        val response = post("fatoora/clear", Fixtures.obj("invoiceXml" to Fixtures.invoiceXml))
        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertTrue(response.bodyAsText().contains("binarySecurityToken"))
    }

    @Test
    fun upstreamValidationFailureIsMappedAndCarriesDetails() {
        val fake = Fake(status = 400, response = """{"validationResults":{"status":"ERROR","infoMessages":[],"warningMessages":[],"errorMessages":[{"type":"ERROR","code":"X","category":"C","message":"bad invoice","status":"ERROR"}]}}""")
        try {
            rest(mapOf("ZATCA_BASE_URL" to fake.url)) {
                val response = post("fatoora/compliance-check", Fixtures.obj("invoiceXml" to Fixtures.invoiceXml, "binarySecurityToken" to "T", "secret" to "SECRETVALUE"))
                assertEquals(HttpStatusCode.UnprocessableEntity, response.status)
                val text = response.bodyAsText()
                assertFalse(text.contains("SECRETVALUE"))
                val error = parse(text).getValue("error").jsonObject
                assertEquals("fatoora_error", error.str("type"))
                assertEquals(400, (error.getValue("httpStatus") as JsonPrimitive).content.toInt())
                val messages = error.getValue("validationResults").jsonObject.getValue("errorMessages").jsonArray
                assertEquals("bad invoice", (messages[0] as JsonObject).str("message"))
            }
        } finally {
            fake.server.stop(0)
        }
    }

    @Test
    fun mcpHttpEndpointAnswersInitialize() = testApplication {
        val settings = Settings(emptyMap())
        application { zatcaModule(Options(Mode.SERVE, "127.0.0.1", 0), ZatcaTools(settings), settings) }
        val response = client.post("/mcp") {
            contentType(ContentType.Application.Json)
            header("Accept", "application/json, text/event-stream")
            header("Host", "localhost")
            setBody("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"t","version":"1"}}}""")
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        val json = parse(response.bodyAsText())
        assertEquals("zatca-kotlin-mcp", json.getValue("result").jsonObject.getValue("serverInfo").jsonObject.str("name"))
        assertTrue(response.headers["Mcp-Session-Id"] != null)
    }

    @Test
    fun mcpHttpRequiresApiKeyWhenConfigured() = testApplication {
        val settings = Settings(mapOf("ZATCA_MCP_API_KEY" to "k-1"))
        application { zatcaModule(Options(Mode.SERVE, "127.0.0.1", 0), ZatcaTools(settings), settings) }
        val response = client.post("/mcp") {
            contentType(ContentType.Application.Json)
            header("Accept", "application/json, text/event-stream")
            setBody("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"t","version":"1"}}}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun optionsParse() {
        val defaults = parseOptions(emptyList(), emptyMap())
        assertEquals(Mode.STDIO, defaults.mode)
        val serve = parseOptions(listOf("serve", "--port", "9000", "--host", "0.0.0.0"), emptyMap())
        assertEquals(Mode.SERVE, serve.mode)
        assertEquals(9000, serve.port)
        assertEquals("0.0.0.0", serve.host)
        assertEquals(Mode.REST, parseOptions(listOf("rest"), mapOf("ZATCA_MCP_PORT" to "7000")).mode)
        assertEquals(7000, parseOptions(listOf("rest"), mapOf("ZATCA_MCP_PORT" to "7000")).port)
        kotlin.test.assertFailsWith<IllegalArgumentException> { parseOptions(listOf("bogus"), emptyMap()) }
    }
}
