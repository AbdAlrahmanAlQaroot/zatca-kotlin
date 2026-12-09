package io.github.zatcakotlin.mcp

import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class Prop(val name: String, val description: String, val values: List<String>? = null, val type: String = "string")

fun prop(name: String, description: String, values: List<String>? = null): Prop = Prop(name, description, values)

fun schemaOf(properties: List<Prop>, required: List<String> = emptyList()): ToolSchema =
    ToolSchema(
        properties = buildJsonObject {
            properties.forEach { p ->
                put(
                    p.name,
                    buildJsonObject {
                        put("type", p.type)
                        put("description", p.description)
                        p.values?.let { v -> put("enum", JsonArray(v.map { JsonPrimitive(it) })) }
                    },
                )
            }
        },
        required = required.ifEmpty { null },
    )

val INVOICE_PROPS = listOf(
    prop("invoiceXml", "UBL invoice XML as plain text. Provide this or invoiceXmlBase64."),
    prop("invoiceXmlBase64", "UBL invoice XML as Base64. Provide this or invoiceXml."),
)

val ENVIRONMENT_PROP = prop(
    "environment",
    "ZATCA environment: sandbox (developer portal), simulation or production. Defaults to the ZATCA_ENVIRONMENT variable, then sandbox.",
    listOf("sandbox", "simulation", "production"),
)

val CREDENTIAL_PROPS = listOf(
    prop("binarySecurityToken", "CSID binary security token. Falls back to the ZATCA_BINARY_SECURITY_TOKEN variable."),
    prop("secret", "CSID secret. Falls back to the ZATCA_SECRET variable."),
)

val LAYOUT_PROP = prop(
    "qrLayout",
    "QR layout: STANDARD (default, accepted by the ZATCA API) or SDK_3_0_8 (only for the offline SDK 3.0.8 validator).",
    listOf("STANDARD", "SDK_3_0_8"),
)

val SUBMISSION_PROPS = INVOICE_PROPS + listOf(
    prop("invoiceHash", "Invoice hash as Base64. Computed from the XML when omitted."),
    prop("uuid", "Invoice UUID. Read from the invoice cbc:UUID element when omitted."),
)
