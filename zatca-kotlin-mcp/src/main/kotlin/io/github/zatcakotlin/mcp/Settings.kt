package io.github.zatcakotlin.mcp

import io.github.zatcakotlin.api.Credentials
import io.github.zatcakotlin.api.Environment
import io.github.zatcakotlin.api.FatooraClient

class Settings(
    private val env: Map<String, String> = System.getenv(),
    val baseUrlOverride: String? = env["ZATCA_BASE_URL"]?.takeIf { it.isNotBlank() },
) {
    val defaultEnvironment: Environment =
        env["ZATCA_ENVIRONMENT"]?.takeIf { it.isNotBlank() }?.let { value ->
            Environment.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: throw IllegalArgumentException("ZATCA_ENVIRONMENT must be one of ${Environment.entries.joinToString { it.name.lowercase() }}")
        } ?: Environment.SANDBOX

    val apiKey: String? = env["ZATCA_MCP_API_KEY"]?.takeIf { it.isNotBlank() }

    val allowedHosts: List<String>? =
        env["ZATCA_MCP_ALLOWED_HOSTS"]?.takeIf { it.isNotBlank() }?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }

    fun client(args: Args): FatooraClient {
        val language = args.optional("language") ?: "en"
        val environment = args.environment(defaultEnvironment)
        return baseUrlOverride?.let { FatooraClient(it, language) } ?: FatooraClient(environment, language)
    }

    fun credentials(args: Args): Credentials {
        val token = args.optional("binarySecurityToken") ?: env["ZATCA_BINARY_SECURITY_TOKEN"]?.takeIf { it.isNotBlank() }
        val secret = args.optional("secret") ?: env["ZATCA_SECRET"]?.takeIf { it.isNotBlank() }
        if (token == null || secret == null) {
            throw ToolInputException("binarySecurityToken and secret are required (or set ZATCA_BINARY_SECURITY_TOKEN and ZATCA_SECRET)")
        }
        return Credentials(token, secret)
    }

    fun otp(args: Args): String =
        args.optional("otp") ?: env["ZATCA_OTP"]?.takeIf { it.isNotBlank() }
            ?: throw ToolInputException("otp is required (or set ZATCA_OTP)")
}
