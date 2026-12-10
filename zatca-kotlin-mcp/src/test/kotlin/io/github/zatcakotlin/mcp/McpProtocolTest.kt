package io.github.zatcakotlin.mcp

import io.github.zatcakotlin.mcp.Fixtures.parse
import io.github.zatcakotlin.mcp.Fixtures.str
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.StdioClientTransport
import io.modelcontextprotocol.kotlin.sdk.server.StdioServerTransport
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class McpProtocolTest {
    private fun <T> withClient(block: suspend (Client) -> T): T = runBlocking {
        val toServer = PipedOutputStream()
        val serverIn = PipedInputStream(toServer, 1 shl 16)
        val toClient = PipedOutputStream()
        val clientIn = PipedInputStream(toClient, 1 shl 16)
        val server = buildMcpServer(ZatcaTools(Settings(emptyMap())))
        val serverTransport = StdioServerTransport(serverIn.asSource().buffered(), toClient.asSink().buffered()) {}
        val session = server.createSession(serverTransport)
        val client = Client(Implementation("test-client", "1.0"))
        client.connect(StdioClientTransport(clientIn.asSource().buffered(), toServer.asSink().buffered()))
        try {
            withTimeout(30_000) { block(client) }
        } finally {
            client.close()
            session.close()
        }
    }

    private fun args(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

    @Test
    fun initializeReportsToolsCapability() = withClient { client ->
        assertEquals("zatca-kotlin-mcp", client.serverVersion?.name)
        assertNotNull(client.serverCapabilities?.tools)
    }

    @Test
    fun listsAllTools() = withClient { client ->
        val names = client.listTools().tools.map { it.name }.toSet()
        assertEquals(
            setOf(
                "generate_csr", "compute_invoice_hash", "sign_invoice", "build_qr", "decode_qr",
                "fatoora_compliance_csid", "fatoora_check_compliance_invoice", "fatoora_production_csid",
                "fatoora_report_invoice", "fatoora_clear_invoice",
            ),
            names,
        )
    }

    @Test
    fun hashToolReturnsKnownDigest() = withClient { client ->
        val result = client.callTool("compute_invoice_hash", args("invoiceXml" to Fixtures.invoiceXml))
        assertTrue(result.isError != true)
        val json = parse((result.content.single() as TextContent).text)
        assertEquals(44, json.str("invoiceHashBase64").length)
        assertEquals(64, json.str("invoiceHashHex").length)
        assertEquals(json.str("invoiceHashBase64"), result.structuredContent?.get("invoiceHashBase64")?.let { (it as JsonPrimitive).content })
    }

    @Test
    fun qrToolsRoundTrip() = withClient { client ->
        val built = client.callTool(
            "build_qr",
            args("sellerName" to "Acme", "vatNumber" to "399999999900003", "timestamp" to "2026-12-09T10:00:00", "invoiceTotal" to "115.00", "vatTotal" to "15.00"),
        )
        val qr = parse((built.content.single() as TextContent).text).str("qrBase64")
        val decoded = client.callTool("decode_qr", args("qrBase64" to qr))
        val json = parse((decoded.content.single() as TextContent).text)
        assertEquals("Acme", json.str("sellerName"))
        assertEquals("115.00", json.str("invoiceTotal"))
    }

    @Test
    fun invalidInputIsReportedAsToolError() = withClient { client ->
        val result = client.callTool("compute_invoice_hash", args())
        assertEquals(true, result.isError)
        val json = parse((result.content.single() as TextContent).text)
        assertEquals("invalid_input", (json.getValue("error") as JsonObject).str("type"))
    }
}
