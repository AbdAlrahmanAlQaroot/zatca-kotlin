package io.github.zatcakotlin.mcp

import io.github.zatcakotlin.api.Environment
import io.github.zatcakotlin.qr.QrLayout
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Base64

class ToolInputException(message: String) : RuntimeException(message)

class Args(private val json: JsonObject) {
    fun optional(name: String): String? {
        val value = json[name] ?: return null
        if (value is JsonNull) return null
        val primitive = value as? JsonPrimitive ?: throw ToolInputException("$name must be a string")
        return primitive.content.takeIf { it.isNotBlank() }
    }

    fun required(name: String): String =
        optional(name) ?: throw ToolInputException("$name is required")

    fun xml(): ByteArray {
        val plain = optional("invoiceXml")
        val encoded = optional("invoiceXmlBase64")
        if (plain != null && encoded != null) throw ToolInputException("provide only one of invoiceXml and invoiceXmlBase64")
        if (plain != null) return plain.toByteArray(Charsets.UTF_8)
        if (encoded != null) return decodeBase64("invoiceXmlBase64", encoded)
        throw ToolInputException("invoiceXml or invoiceXmlBase64 is required")
    }

    fun base64(name: String): ByteArray? = optional(name)?.let { decodeBase64(name, it) }

    fun layout(): QrLayout {
        val value = optional("qrLayout") ?: return QrLayout.STANDARD
        return QrLayout.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
            ?: throw ToolInputException("qrLayout must be one of ${QrLayout.entries.joinToString()}")
    }

    fun environment(default: Environment): Environment {
        val value = optional("environment") ?: return default
        return Environment.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
            ?: throw ToolInputException("environment must be one of ${Environment.entries.joinToString { it.name.lowercase() }}")
    }

    private fun decodeBase64(name: String, value: String): ByteArray =
        try {
            Base64.getMimeDecoder().decode(value)
        } catch (e: IllegalArgumentException) {
            throw ToolInputException("$name is not valid Base64")
        }
}
