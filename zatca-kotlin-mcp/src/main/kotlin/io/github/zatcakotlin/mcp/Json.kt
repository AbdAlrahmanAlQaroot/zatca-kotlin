package io.github.zatcakotlin.mcp

import io.github.zatcakotlin.api.ApiError
import io.github.zatcakotlin.api.FatooraException
import io.github.zatcakotlin.api.ValidationMessage
import io.github.zatcakotlin.api.ValidationResults
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

fun text(value: String?): JsonElement = if (value == null) JsonNull else JsonPrimitive(value)

fun messageJson(m: ValidationMessage): JsonObject = buildJsonObject {
    put("type", text(m.type))
    put("code", text(m.code))
    put("category", text(m.category))
    put("message", text(m.message))
    put("status", text(m.status))
}

fun validationJson(v: ValidationResults?): JsonElement {
    if (v == null) return JsonNull
    return buildJsonObject {
        put("status", text(v.status))
        put("infoMessages", JsonArray(v.infoMessages.map(::messageJson)))
        put("warningMessages", JsonArray(v.warningMessages.map(::messageJson)))
        put("errorMessages", JsonArray(v.errorMessages.map(::messageJson)))
    }
}

fun errorsJson(errors: List<ApiError>): JsonArray = JsonArray(
    errors.map {
        buildJsonObject {
            put("category", text(it.category))
            put("code", text(it.code))
            put("message", text(it.message))
        }
    },
)

class ToolFailure(val status: Int, val body: JsonObject)

fun failureOf(e: Throwable): ToolFailure = when (e) {
    is ToolInputException -> ToolFailure(
        400,
        buildJsonObject { put("error", buildJsonObject { put("type", "invalid_input"); put("message", e.message ?: "invalid input") }) },
    )
    is IllegalArgumentException -> ToolFailure(
        400,
        buildJsonObject { put("error", buildJsonObject { put("type", "invalid_input"); put("message", e.message ?: "invalid input") }) },
    )
    is FatooraException -> ToolFailure(
        when (e) {
            is FatooraException.Unauthorized -> 401
            is FatooraException.BadRequest, is FatooraException.NotAcceptable, is FatooraException.Conflict -> 422
            else -> 502
        },
        buildJsonObject {
            put(
                "error",
                buildJsonObject {
                    put("type", "fatoora_error")
                    put("message", e.message ?: "Fatoora request failed")
                    put("httpStatus", e.httpStatus)
                    put("errors", errorsJson(e.errors))
                    put("validationResults", validationJson(e.validationResults))
                },
            )
        },
    )
    is java.io.IOException -> ToolFailure(
        502,
        buildJsonObject { put("error", buildJsonObject { put("type", "network_error"); put("message", e.message ?: "network error") }) },
    )
    else -> ToolFailure(
        500,
        buildJsonObject { put("error", buildJsonObject { put("type", "internal_error"); put("message", e.message ?: e.javaClass.simpleName) }) },
    )
}
