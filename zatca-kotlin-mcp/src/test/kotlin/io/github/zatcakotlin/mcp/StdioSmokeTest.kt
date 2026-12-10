package io.github.zatcakotlin.mcp

import io.github.zatcakotlin.mcp.Fixtures.parse
import io.github.zatcakotlin.mcp.Fixtures.str
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.BufferedReader
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StdioSmokeTest {
    @Test
    fun builtAppSpeaksJsonRpcOverStdio() {
        val dist = File(System.getProperty("zatca.mcp.dist") ?: error("zatca.mcp.dist not set"))
        val script = File(dist, "bin/zatca-kotlin-mcp")
        assertTrue(script.isFile, "installDist output missing: $script")
        val builder = ProcessBuilder(script.path, "stdio")
        builder.environment()["JAVA_HOME"] = System.getProperty("java.home")
        val process = builder.start()
        try {
            val writer = process.outputStream.bufferedWriter()
            val reader: BufferedReader = process.inputStream.bufferedReader()
            fun send(line: String) {
                writer.write(line)
                writer.newLine()
                writer.flush()
            }
            fun receive(): String = reader.readLine() ?: error("server closed stdout")

            send("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"smoke","version":"1"}}}""")
            val init = parse(receive())
            assertEquals("zatca-kotlin-mcp", init.getValue("result").jsonObject.getValue("serverInfo").jsonObject.str("name"))
            send("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
            send("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
            val list = parse(receive())
            assertEquals(10, list.getValue("result").jsonObject.getValue("tools").jsonArray.size)
            send("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"compute_invoice_hash","arguments":{"invoiceXml":"<Invoice xmlns=\"urn:oasis:names:specification:ubl:schema:xsd:Invoice-2\"/>"}}}""")
            val call = parse(receive())
            val structured = call.getValue("result").jsonObject.getValue("structuredContent").jsonObject
            assertEquals("wCC7IEL9S5dAQxWXvHmU99s0wmgQ9FVSneFMtP5CF5o=", structured.str("invoiceHashBase64"))
            writer.close()
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "server did not exit after stdin closed")
        } finally {
            process.destroyForcibly()
        }
    }
}
