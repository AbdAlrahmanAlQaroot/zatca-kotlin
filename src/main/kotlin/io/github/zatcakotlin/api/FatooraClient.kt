package io.github.zatcakotlin.api

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

public class FatooraClient(
    baseUrl: String,
    private val language: String = "en",
    private val httpClient: HttpClient = HttpClient.newHttpClient(),
    private val timeout: Duration = Duration.ofSeconds(60),
) {
    public constructor(
        environment: Environment,
        language: String = "en",
        httpClient: HttpClient = HttpClient.newHttpClient(),
        timeout: Duration = Duration.ofSeconds(60),
    ) : this(environment.baseUrl, language, httpClient, timeout)

    private val base = baseUrl.trimEnd('/')

    public fun requestComplianceCsid(csrBase64: String, otp: String): CsidResponse {
        val (_, body) = send("POST", "/compliance", Json.write(mapOf("csr" to csrBase64)), mapOf("OTP" to otp))
        return ResponseParser.csid(body)
    }

    public fun checkComplianceInvoice(credentials: Credentials, submission: InvoiceSubmission): ComplianceCheckResponse {
        val (_, body) = send("POST", "/compliance/invoices", invoiceJson(submission), authHeaders(credentials))
        return ResponseParser.compliance(body)
    }

    public fun requestProductionCsid(credentials: Credentials, complianceRequestId: String): CsidResponse {
        val (_, body) = send(
            "POST",
            "/production/csids",
            Json.write(mapOf("compliance_request_id" to complianceRequestId)),
            authHeaders(credentials),
        )
        return ResponseParser.csid(body)
    }

    public fun renewProductionCsid(credentials: Credentials, csrBase64: String, otp: String): CsidResponse {
        val (_, body) = send(
            "PATCH",
            "/production/csids",
            Json.write(mapOf("csr" to csrBase64)),
            authHeaders(credentials) + ("OTP" to otp),
        )
        return ResponseParser.csid(body)
    }

    public fun reportInvoice(credentials: Credentials, submission: InvoiceSubmission): ReportingResponse {
        val (status, body) = send(
            "POST",
            "/invoices/reporting/single",
            invoiceJson(submission),
            authHeaders(credentials) + ("Clearance-Status" to "0"),
        )
        return ResponseParser.reporting(status, body)
    }

    public fun clearInvoice(credentials: Credentials, submission: InvoiceSubmission): ClearanceResponse {
        val (status, body) = send(
            "POST",
            "/invoices/clearance/single",
            invoiceJson(submission),
            authHeaders(credentials) + ("Clearance-Status" to "1"),
        )
        return ResponseParser.clearance(status, body)
    }

    private fun invoiceJson(s: InvoiceSubmission) =
        Json.write(mapOf("invoiceHash" to s.invoiceHash, "uuid" to s.uuid, "invoice" to s.invoice))

    private fun authHeaders(credentials: Credentials) = mapOf("Authorization" to credentials.basicAuthHeader())

    private fun send(
        method: String,
        path: String,
        json: String,
        headers: Map<String, String>,
    ): Pair<Int, Map<String, Any?>> {
        val builder = HttpRequest.newBuilder(URI.create(base + path))
            .timeout(timeout)
            .header("Accept", "application/json")
            .header("Accept-Language", language)
            .header("Accept-Version", ACCEPT_VERSION)
            .header("Content-Type", "application/json")
        headers.forEach { (k, v) -> builder.header(k, v) }
        builder.method(method, HttpRequest.BodyPublishers.ofString(json))
        val response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        val status = response.statusCode()
        if (status !in 200..299) throw ResponseParser.failure(status, response.body().orEmpty())
        return status to ResponseParser.obj(response.body().orEmpty())
    }

    private companion object {
        const val ACCEPT_VERSION = "V2"
    }
}
