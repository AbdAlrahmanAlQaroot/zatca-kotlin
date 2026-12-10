package io.github.zatcakotlin.mcp

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.request.path
import io.modelcontextprotocol.kotlin.sdk.server.StdioServerTransport
import io.modelcontextprotocol.kotlin.sdk.server.mcpStreamableHttp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import kotlin.system.exitProcess

enum class Mode(val cliName: String, val mcpHttp: Boolean, val rest: Boolean) {
    STDIO("stdio", false, false),
    MCP_HTTP("mcp-http", true, false),
    REST("rest", false, true),
    SERVE("serve", true, true),
}

class Options(val mode: Mode, val host: String, val port: Int)

fun parseOptions(args: List<String>, env: Map<String, String> = System.getenv()): Options {
    var mode = Mode.STDIO
    var host = env["ZATCA_MCP_HOST"] ?: "127.0.0.1"
    var port = env["ZATCA_MCP_PORT"]?.toIntOrNull() ?: 8080
    var index = 0
    var modeSeen = false
    while (index < args.size) {
        when (val arg = args[index]) {
            "--host" -> host = args.getOrNull(++index) ?: throw IllegalArgumentException("--host needs a value")
            "--port" -> port = args.getOrNull(++index)?.toIntOrNull() ?: throw IllegalArgumentException("--port needs a number")
            else -> {
                if (modeSeen) throw IllegalArgumentException("unexpected argument $arg")
                mode = Mode.entries.firstOrNull { it.cliName == arg } ?: throw IllegalArgumentException("unknown mode $arg")
                modeSeen = true
            }
        }
        index++
    }
    require(port in 1..65535) { "port must be between 1 and 65535" }
    return Options(mode, host, port)
}

const val USAGE = "usage: zatca-kotlin-mcp [stdio|mcp-http|rest|serve] [--host HOST] [--port PORT]"

fun Application.zatcaModule(options: Options, tools: ZatcaTools, settings: Settings) {
    if (settings.apiKey != null) {
        intercept(ApplicationCallPipeline.Plugins) {
            val path = call.request.path()
            if ((path == "/mcp" || path.startsWith("/mcp/")) && !authorized(settings, call.request.header("X-Api-Key"))) {
                call.respondJson(HttpStatusCode.Unauthorized, errorBody("unauthorized", "missing or invalid X-Api-Key"))
                finish()
            }
        }
    }
    if (options.mcpHttp) {
        mcpStreamableHttp(allowedHosts = settings.allowedHosts) { buildMcpServer(tools) }
    }
    if (options.rest) {
        restApi(tools, settings)
    }
}

private val Options.mcpHttp get() = mode.mcpHttp
private val Options.rest get() = mode.rest

fun runStdio(tools: ZatcaTools, protocolOut: java.io.OutputStream) = runBlocking {
    val server = buildMcpServer(tools)
    val transport = StdioServerTransport(System.`in`.asSource().buffered(), protocolOut.asSink().buffered()) {}
    val closed = CompletableDeferred<Unit>()
    val session = server.createSession(transport)
    session.onClose { closed.complete(Unit) }
    closed.await()
}

fun main(args: Array<String>) {
    val protocolOut = System.out
    System.setOut(System.err)
    val options = try {
        parseOptions(args.toList())
    } catch (e: IllegalArgumentException) {
        System.err.println("${e.message}\n$USAGE")
        exitProcess(2)
    }
    val settings = try {
        Settings()
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        exitProcess(2)
    }
    val tools = ZatcaTools(settings)
    if (options.mode == Mode.STDIO) {
        System.err.println("$SERVER_NAME $SERVER_VERSION: MCP over stdio")
        runStdio(tools, protocolOut)
        return
    }
    System.err.println("$SERVER_NAME $SERVER_VERSION: ${options.mode.cliName} on http://${options.host}:${options.port}")
    embeddedServer(CIO, host = options.host, port = options.port) {
        zatcaModule(options, tools, settings)
    }.start(wait = true)
}
