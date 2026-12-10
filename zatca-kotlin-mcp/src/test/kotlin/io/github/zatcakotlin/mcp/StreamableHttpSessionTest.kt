package io.github.zatcakotlin.mcp

import io.github.zatcakotlin.mcp.Fixtures.parse
import io.github.zatcakotlin.mcp.Fixtures.str
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO as ClientCIO
import io.ktor.client.plugins.sse.SSE
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StreamableHttpSessionTest {
    private fun args(vararg pairs: Pair<String, String>) = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

    private fun <T> withHttpClient(block: suspend (Client) -> T): T {
        val settings = Settings(emptyMap())
        val tools = ZatcaTools(settings)
        val server = embeddedServer(CIO, host = "127.0.0.1", port = 0) {
            zatcaModule(Options(Mode.MCP_HTTP, "127.0.0.1", 0), tools, settings)
        }
        server.start(wait = false)
        val port = runBlocking { server.engine.resolvedConnectors().first().port }
        val http = HttpClient(ClientCIO) { install(SSE) }
        val client = Client(Implementation("http-test-client", "1.0"))
        return try {
            runBlocking {
                withTimeout(60_000) {
                    client.connect(StreamableHttpClientTransport(http, "http://127.0.0.1:$port/mcp"))
                    block(client)
                }
            }
        } finally {
            runCatching { runBlocking { client.close() } }
            http.close()
            server.stop(0, 0)
        }
    }

    @Test
    fun sessionInitializesListsAndCallsTools() = withHttpClient { client ->
        assertEquals("zatca-kotlin-mcp", client.serverVersion?.name)
        assertNotNull(client.serverCapabilities?.tools)
        assertEquals(10, client.listTools().tools.size)
        val result = client.callTool("compute_invoice_hash", args("invoiceXml" to Fixtures.invoiceXml))
        assertTrue(result.isError != true)
        assertEquals(44, parse((result.content.single() as TextContent).text).str("invoiceHashBase64").length)
    }

    @Test
    fun decodeQrSuggestsLayoutOverHttp() = withHttpClient { client ->
        val signed = client.callTool(
            "sign_invoice",
            args("invoiceXml" to Fixtures.invoiceXml, "privateKey" to Fixtures.privateKey, "certificate" to Fixtures.certificate, "qrLayout" to "SDK_3_0_8"),
        )
        assertTrue(signed.isError != true)
        val qr = parse((signed.content.single() as TextContent).text).str("qrBase64")
        val wrong = client.callTool("decode_qr", args("qrBase64" to qr))
        assertEquals(true, wrong.isError)
        assertTrue((wrong.content.single() as TextContent).text.contains("qrLayout=SDK_3_0_8"))
        val right = client.callTool("decode_qr", args("qrBase64" to qr, "qrLayout" to "SDK_3_0_8"))
        assertTrue(right.isError != true)
    }
}
