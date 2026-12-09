package io.github.zatcakotlin.api

public enum class Environment(public val baseUrl: String, public val templateName: String) {
    SANDBOX("https://gw-fatoora.zatca.gov.sa/e-invoicing/developer-portal", "TSTZATCA-Code-Signing"),
    SIMULATION("https://gw-fatoora.zatca.gov.sa/e-invoicing/simulation", "PREZATCA-Code-Signing"),
    PRODUCTION("https://gw-fatoora.zatca.gov.sa/e-invoicing/core", "ZATCA-Code-Signing"),
}
