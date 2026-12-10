package io.github.zatcakotlin.mcp

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentLength
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest

const val MAX_BODY_BYTES = 16L * 1024 * 1024

private val prettyJson = Json { prettyPrint = true }

fun authorized(settings: Settings, presented: String?): Boolean {
    val expected = settings.apiKey ?: return true
    if (presented == null) return false
    return MessageDigest.isEqual(expected.toByteArray(), presented.toByteArray())
}

fun Application.restApi(tools: ZatcaTools, settings: Settings) {
    routing {
        get("/health") {
            call.respondJson(HttpStatusCode.OK, buildJsonObject { put("status", "ok"); put("name", SERVER_NAME); put("version", SERVER_VERSION) })
        }
        route("/api/v1") {
            get("/tools") {
                if (!call.checkKey(settings)) return@get
                val list = tools.all.map {
                    buildJsonObject {
                        put("name", it.name)
                        put("method", "POST")
                        put("path", "/api/v1/${it.restPath}")
                        put("description", it.description)
                    }
                }
                call.respondJson(HttpStatusCode.OK, buildJsonObject { put("tools", JsonArray(list)) })
            }
            post("/{path...}") {
                if (!call.checkKey(settings)) return@post
                val path = call.parameters.getAll("path").orEmpty().joinToString("/")
                val def = tools.findByRestPath(path)
                if (def == null) {
                    call.respondJson(HttpStatusCode.NotFound, errorBody("not_found", "unknown endpoint /api/v1/$path"))
                    return@post
                }
                val length = call.request.contentLength()
                if (length != null && length > MAX_BODY_BYTES) {
                    call.respondJson(HttpStatusCode.PayloadTooLarge, errorBody("payload_too_large", "request body exceeds $MAX_BODY_BYTES bytes"))
                    return@post
                }
                val body = call.receiveText()
                val input: JsonObject = try {
                    if (body.isBlank()) JsonObject(emptyMap()) else (Json.parseToJsonElement(body) as? JsonObject
                        ?: throw ToolInputException("request body must be a JSON object"))
                } catch (e: ToolInputException) {
                    call.respondJson(HttpStatusCode.BadRequest, errorBody("invalid_input", e.message ?: "invalid input"))
                    return@post
                } catch (e: Exception) {
                    call.respondJson(HttpStatusCode.BadRequest, errorBody("invalid_json", "request body is not valid JSON"))
                    return@post
                }
                try {
                    call.respondJson(HttpStatusCode.OK, def.handler(input))
                } catch (e: Exception) {
                    val failure = failureOf(e)
                    call.respondJson(HttpStatusCode.fromValue(failure.status), failure.body)
                }
            }
        }
    }
}

fun errorBody(type: String, message: String): JsonObject =
    buildJsonObject { put("error", buildJsonObject { put("type", type); put("message", message) }) }

suspend fun ApplicationCall.checkKey(settings: Settings): Boolean {
    if (authorized(settings, request.header("X-Api-Key"))) return true
    respondJson(HttpStatusCode.Unauthorized, errorBody("unauthorized", "missing or invalid X-Api-Key"))
    return false
}

suspend fun ApplicationCall.respondJson(status: HttpStatusCode, body: JsonElement) {
    response.headers.append(HttpHeaders.CacheControl, "no-store")
    respondText(prettyJson.encodeToString(JsonElement.serializer(), body), ContentType.Application.Json, status)
}
