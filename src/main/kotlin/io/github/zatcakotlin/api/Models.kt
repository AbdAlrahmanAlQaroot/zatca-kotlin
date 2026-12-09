package io.github.zatcakotlin.api

import java.math.BigDecimal
import java.util.Base64

public data class ValidationMessage(
    val type: String?,
    val code: String?,
    val category: String?,
    val message: String?,
    val status: String?,
)

public data class ValidationResults(
    val infoMessages: List<ValidationMessage>,
    val warningMessages: List<ValidationMessage>,
    val errorMessages: List<ValidationMessage>,
    val status: String?,
)

public data class ApiError(val category: String?, val code: String?, val message: String?)

public data class Credentials(val binarySecurityToken: String, val secret: String) {
    public fun basicAuthHeader(): String =
        "Basic " + Base64.getEncoder().encodeToString("$binarySecurityToken:$secret".toByteArray(Charsets.UTF_8))

    override fun toString(): String = "Credentials(binarySecurityToken=$binarySecurityToken, secret=<redacted>)"
}

public data class CsidResponse(
    val requestId: String?,
    val tokenType: String?,
    val dispositionMessage: String?,
    val binarySecurityToken: String?,
    val secret: String?,
    val errors: List<ApiError>,
) {
    public fun credentials(): Credentials =
        Credentials(
            requireNotNull(binarySecurityToken) { "response has no binarySecurityToken" },
            requireNotNull(secret) { "response has no secret" },
        )

    override fun toString(): String =
        "CsidResponse(requestId=$requestId, tokenType=$tokenType, dispositionMessage=$dispositionMessage, " +
            "binarySecurityToken=$binarySecurityToken, secret=<redacted>, errors=$errors)"
}

public class InvoiceSubmission(
    public val invoiceHash: String,
    public val uuid: String,
    invoiceXml: ByteArray,
) {
    public val invoice: String = Base64.getEncoder().encodeToString(invoiceXml)
}

public data class ComplianceCheckResponse(
    val validationResults: ValidationResults?,
    val reportingStatus: String?,
    val clearanceStatus: String?,
    val qrSellerStatus: String?,
    val qrBuyerStatus: String?,
)

public data class ReportingResponse(
    val httpStatus: Int,
    val validationResults: ValidationResults?,
    val reportingStatus: String?,
)

public data class ClearanceResponse(
    val httpStatus: Int,
    val validationResults: ValidationResults?,
    val clearanceStatus: String?,
    val clearedInvoice: String?,
) {
    public fun clearedInvoiceXml(): ByteArray? = clearedInvoice?.let { Base64.getMimeDecoder().decode(it) }
}

public sealed class FatooraException(
    public val httpStatus: Int,
    public val errors: List<ApiError>,
    public val validationResults: ValidationResults?,
    message: String,
) : RuntimeException(message) {
    public class BadRequest(errors: List<ApiError>, validationResults: ValidationResults?, message: String) :
        FatooraException(400, errors, validationResults, message)

    public class Unauthorized(errors: List<ApiError>, message: String) :
        FatooraException(401, errors, null, message)

    public class NotAcceptable(errors: List<ApiError>, message: String) :
        FatooraException(406, errors, null, message)

    public class Conflict(errors: List<ApiError>, validationResults: ValidationResults?, message: String) :
        FatooraException(409, errors, validationResults, message)

    public class ServerError(httpStatus: Int, errors: List<ApiError>, message: String) :
        FatooraException(httpStatus, errors, null, message)

    public class Unexpected(httpStatus: Int, errors: List<ApiError>, message: String) :
        FatooraException(httpStatus, errors, null, message)
}

internal object ResponseParser {
    @Suppress("UNCHECKED_CAST")
    fun obj(text: String): Map<String, Any?> =
        if (text.isBlank()) emptyMap() else (Json.parse(text) as? Map<String, Any?> ?: emptyMap())

    fun text(v: Any?): String? = when (v) {
        null -> null
        is BigDecimal -> v.toPlainString()
        else -> v.toString()
    }

    private fun message(m: Map<String, Any?>) =
        ValidationMessage(text(m["type"]), text(m["code"]), text(m["category"]), text(m["message"]), text(m["status"]))

    private fun messages(v: Any?): List<ValidationMessage> =
        (v as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map {
            @Suppress("UNCHECKED_CAST")
            message(it as Map<String, Any?>)
        }

    fun validationResults(v: Any?): ValidationResults? {
        val m = v as? Map<*, *> ?: return null
        return ValidationResults(
            messages(m["infoMessages"]),
            messages(m["warningMessages"]),
            messages(m["errorMessages"]),
            text(m["status"]),
        )
    }

    fun errors(body: Map<String, Any?>): List<ApiError> {
        val list = (body["errors"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map {
            ApiError(text(it["category"]), text(it["code"]), text(it["message"]))
        }
        if (list.isNotEmpty()) return list
        if (body["code"] != null || body["message"] != null || body["category"] != null) {
            return listOf(ApiError(text(body["category"]), text(body["code"]), text(body["message"])))
        }
        return emptyList()
    }

    fun csid(body: Map<String, Any?>) = CsidResponse(
        text(body["requestID"]),
        text(body["tokenType"]),
        text(body["dispositionMessage"]),
        text(body["binarySecurityToken"]),
        text(body["secret"]),
        errors(body),
    )

    fun compliance(body: Map<String, Any?>) = ComplianceCheckResponse(
        validationResults(body["validationResults"]),
        text(body["reportingStatus"]),
        text(body["clearanceStatus"]),
        text(body["qrSellerStatus"] ?: body["qrSellertStatus"]),
        text(body["qrBuyerStatus"] ?: body["qrBuyertStatus"]),
    )

    fun reporting(status: Int, body: Map<String, Any?>) =
        ReportingResponse(status, validationResults(body["validationResults"]), text(body["reportingStatus"]))

    fun clearance(status: Int, body: Map<String, Any?>) = ClearanceResponse(
        status,
        validationResults(body["validationResults"]),
        text(body["clearanceStatus"]),
        text(body["clearedInvoice"]),
    )

    fun failure(status: Int, text: String): FatooraException {
        val body = runCatching { obj(text) }.getOrDefault(emptyMap())
        val errors = errors(body)
        val results = validationResults(body["validationResults"])
        val summary = errors.firstOrNull()?.message
            ?: results?.errorMessages?.firstOrNull()?.message
            ?: body["message"]?.toString()
            ?: text.take(200).ifBlank { "HTTP $status" }
        val message = "HTTP $status: $summary"
        return when {
            status == 400 -> FatooraException.BadRequest(errors, results, message)
            status == 401 -> FatooraException.Unauthorized(errors, message)
            status == 406 -> FatooraException.NotAcceptable(errors, message)
            status == 409 -> FatooraException.Conflict(errors, results, message)
            status >= 500 -> FatooraException.ServerError(status, errors, message)
            else -> FatooraException.Unexpected(status, errors, message)
        }
    }
}
