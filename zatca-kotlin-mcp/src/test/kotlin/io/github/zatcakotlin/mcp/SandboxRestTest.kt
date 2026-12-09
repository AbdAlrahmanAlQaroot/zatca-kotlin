package io.github.zatcakotlin.mcp

import io.github.zatcakotlin.mcp.Fixtures.parse
import io.github.zatcakotlin.mcp.Fixtures.str
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Tag
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Tag("sandbox")
class SandboxRestTest {
    private val otp = System.getProperty("zatca.sandbox.otp") ?: "123456"

    private suspend fun ApplicationTestBuilder.call(path: String, body: JsonObject): JsonObject {
        val response = client.post("/api/v1/$path") {
            contentType(ContentType.Application.Json)
            setBody(body.toString())
        }
        val text = response.bodyAsText()
        assertEquals(HttpStatusCode.OK, response.status, "$path -> $text")
        return parse(text)
    }

    private fun invoice(counter: Int, pih: String, now: Instant): String {
        var xml = Fixtures.invoiceXml
        fun sub(regex: String, replacement: String) {
            val pattern = Regex(regex)
            require(pattern.containsMatchIn(xml)) { "template substitution failed: $regex" }
            xml = pattern.replace(xml) { replacement }
        }
        val date = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC).format(now)
        val time = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC).format(now)
        sub("<cbc:ID>SME\\d+</cbc:ID>", "<cbc:ID>SME${"%05d".format(counter)}</cbc:ID>")
        sub("<cbc:UUID>[0-9a-f-]{36}</cbc:UUID>", "<cbc:UUID>${UUID.randomUUID()}</cbc:UUID>")
        sub("<cbc:IssueDate>[^<]+</cbc:IssueDate>", "<cbc:IssueDate>$date</cbc:IssueDate>")
        sub("<cbc:IssueTime>[^<]+</cbc:IssueTime>", "<cbc:IssueTime>$time</cbc:IssueTime>")
        sub("<cbc:UUID>1</cbc:UUID>", "<cbc:UUID>$counter</cbc:UUID>")
        xml = Regex("(<cbc:EmbeddedDocumentBinaryObject mimeCode=\"text/plain\">)[^<]+(</cbc:EmbeddedDocumentBinaryObject>)")
            .replace(xml) { m -> m.groupValues[1] + pih + m.groupValues[2] }
        return xml
    }

    @Test
    fun csrToProductionReportingThroughRest() = testApplication {
        val settings = Settings(mapOf("ZATCA_ENVIRONMENT" to "sandbox"))
        application { zatcaModule(Options(Mode.REST, "127.0.0.1", 0), ZatcaTools(settings), settings) }
        val now = Instant.now().minusSeconds(120)
        val csr = call("csr", Fixtures.obj(*Fixtures.csrInput.map { if (it.first == "serialNumber") "serialNumber" to UUID.randomUUID().toString() else it }.toTypedArray()))
        val compliance = call("fatoora/compliance-csid", Fixtures.obj("csrBase64" to csr.str("csrBase64"), "otp" to otp))
        assertTrue(compliance.str("requestId").isNotBlank())
        var pih = "NWZlY2ViNjZmZmM4NmYzOGQ5NTI3ODZjNmQ2OTZjNzljMmRiYzIzOWRkNGU5MWI0NjcyOWQ3M2EyN2ZiNTdlOQ=="
        val signed = call(
            "sign",
            Fixtures.obj(
                "invoiceXml" to invoice(1, pih, now),
                "privateKey" to csr.str("privateKeyPem"),
                "certificate" to compliance.str("binarySecurityToken"),
                "signingTime" to now.toString().substringBefore('.').removeSuffix("Z") + "Z",
            ),
        )
        val check = call(
            "fatoora/compliance-check",
            Fixtures.obj(
                "invoiceXml" to signed.str("signedXml"),
                "binarySecurityToken" to compliance.str("binarySecurityToken"),
                "secret" to compliance.str("secret"),
            ),
        )
        assertEquals("REPORTED", check.str("reportingStatus"))
        pih = signed.str("invoiceHashBase64")
        val production = call(
            "fatoora/production-csid",
            Fixtures.obj(
                "complianceRequestId" to compliance.str("requestId"),
                "binarySecurityToken" to compliance.str("binarySecurityToken"),
                "secret" to compliance.str("secret"),
            ),
        )
        val prodSigned = call(
            "sign",
            Fixtures.obj(
                "invoiceXml" to invoice(2, pih, now.plusSeconds(2)),
                "privateKey" to csr.str("privateKeyPem"),
                "certificate" to production.str("binarySecurityToken"),
                "signingTime" to now.plusSeconds(2).toString().substringBefore('.').removeSuffix("Z") + "Z",
            ),
        )
        val reported = call(
            "fatoora/report",
            Fixtures.obj(
                "invoiceXml" to prodSigned.str("signedXml"),
                "binarySecurityToken" to production.str("binarySecurityToken"),
                "secret" to production.str("secret"),
            ),
        )
        assertEquals("REPORTED", reported.str("reportingStatus"))
        assertTrue(reported.getValue("validationResults").jsonObject.containsKey("status"))
    }
}
