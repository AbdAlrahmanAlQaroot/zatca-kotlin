package io.github.zatcakotlin.mcp

import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

const val SERVER_NAME = "zatca-kotlin-mcp"
const val SERVER_VERSION = "0.2.0"

private val pretty = Json { prettyPrint = true }

fun buildMcpServer(tools: ZatcaTools): Server {
    val server = Server(
        Implementation(name = SERVER_NAME, version = SERVER_VERSION),
        ServerOptions(
            capabilities = ServerCapabilities(tools = ServerCapabilities.Tools(listChanged = false)),
        ),
        "Unofficial ZATCA (Saudi Fatoora) e-invoicing toolkit: CSR generation, invoice hashing, XAdES signing, QR TLV and Fatoora API calls. Credentials and keys are used in memory only.",
    )
    tools.all.forEach { def ->
        server.addTool(
            name = def.name,
            description = def.description,
            inputSchema = def.schema,
            title = def.title,
            toolAnnotations = ToolAnnotations(
                title = def.title,
                readOnlyHint = def.readOnly,
                destructiveHint = false,
                openWorldHint = def.network,
            ),
        ) { request ->
            val arguments = request.arguments ?: JsonObject(emptyMap())
            try {
                val result = def.handler(arguments)
                CallToolResult(
                    content = listOf(TextContent(pretty.encodeToString(JsonObject.serializer(), result))),
                    structuredContent = result,
                )
            } catch (e: Exception) {
                val failure = failureOf(e)
                CallToolResult(
                    content = listOf(TextContent(pretty.encodeToString(JsonObject.serializer(), failure.body))),
                    isError = true,
                )
            }
        }
    }
    return server
}
