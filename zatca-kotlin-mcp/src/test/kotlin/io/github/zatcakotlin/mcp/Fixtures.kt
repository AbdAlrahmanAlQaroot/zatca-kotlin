package io.github.zatcakotlin.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

object Fixtures {
    private fun resource(name: String): ByteArray =
        Fixtures::class.java.getResourceAsStream("/fixtures/$name")?.use { it.readBytes() } ?: error("missing fixture $name")

    val invoiceXml: String get() = String(resource("simplified.xml"), Charsets.UTF_8)
    val privateKey: String get() = String(resource("key.pk8.b64"), Charsets.UTF_8).trim()
    val certificate: String get() = String(resource("cert.b64"), Charsets.UTF_8).trim()

    fun obj(vararg pairs: Pair<String, String>): JsonObject = JsonObject(pairs.associate { it.first to JsonPrimitive(it.second) })

    fun parse(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    fun JsonObject.str(name: String): String = getValue(name).jsonPrimitive.content

    val csrInput: Array<Pair<String, String>> = arrayOf(
        "commonName" to "TST-Test",
        "organizationName" to "Test Organization",
        "organizationUnitName" to "Test Branch",
        "vatNumber" to "399999999900003",
        "solutionName" to "TestSolution",
        "model" to "TestModel",
        "serialNumber" to "unit-0001",
        "registeredAddress" to "Test Street Riyadh",
        "businessCategory" to "Testing",
    )
}
