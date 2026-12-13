# zatca-kotlin

[![Maven Central](https://img.shields.io/maven-central/v/io.github.abdalrahmanalqaroot/zatca-kotlin)](https://central.sonatype.com/artifact/io.github.abdalrahmanalqaroot/zatca-kotlin)
[![M8ven Score](https://m8ven.ai/badge/mcp/abdalrahmanalqaroot-zatca-kotlin-cqf9tm?v=9b1e2a890547145b2f8fd7452c2f5c22)](https://m8ven.ai/mcp/abdalrahmanalqaroot-zatca-kotlin-cqf9tm?s=readme)
[![mcprush](https://mcprush.com/badge/zatca-kotlin-mcp/compact.svg)](https://mcprush.com/to/zatca-kotlin-mcp?ref=badge)

Kotlin/JVM library for ZATCA (Saudi Arabia) Phase 2 e-invoicing: invoice hash, XAdES signing, QR, CSR and a Fatoora API client, plus a Spring Boot starter. For JVM teams building Fatoora integrations. Unofficial: written from the public specifications. Validate everything with ZATCA's official SDK before relying on it.

Status: early release, `0.2.0`, available on Maven Central. The API may change. Conformance is checked against ZATCA SDK 3.0.8 and the ZATCA developer-portal sandbox (see Validation status).

## Installation

Gradle (Kotlin DSL):

```kotlin
dependencies {
    implementation("io.github.abdalrahmanalqaroot:zatca-kotlin:0.2.0")
    implementation("io.github.abdalrahmanalqaroot:zatca-kotlin-spring-boot-starter:0.2.0")
}
```

Maven:

```xml
<dependency>
    <groupId>io.github.abdalrahmanalqaroot</groupId>
    <artifactId>zatca-kotlin</artifactId>
    <version>0.2.0</version>
</dependency>
<dependency>
    <groupId>io.github.abdalrahmanalqaroot</groupId>
    <artifactId>zatca-kotlin-spring-boot-starter</artifactId>
    <version>0.2.0</version>
</dependency>
```

The starter already depends on the library; declare the library on its own only when not using Spring Boot. The Kotlin package is `io.github.zatcakotlin`.

To build from source instead: clone this repository and run `./gradlew publishToMavenLocal`, then add `mavenLocal()` to your repositories.

## What works now

- QR: TLV encode and decode for tags 1 to 9, Base64, selected by `QrLayout`. `STANDARD` (default) follows ZATCA's written Security Features standard: tags 1 to 5 are text, tag 6 is the Base64 text of the invoice hash, tag 7 is the Base64 text of the DER ECDSA signature exactly as written in `ds:SignatureValue`, tag 8 is the public key (SubjectPublicKeyInfo DER), tag 9 is the certificate's signature bytes (DER ECDSA) and is written for simplified invoices only (`InvoiceTypeCode` name starting `02`); standard invoices (`01`) carry tags 1 to 8, as in ZATCA's own cleared invoices. `SDK_3_0_8` exists only to check output with the offline SDK 3.0.8 validator; the live ZATCA API rejects it, so use `STANDARD` for real submissions. It keeps the layout the public SDK 3.0.8 download produces and accepts (tag 7 public key, tags 8 and 9 the R and S integers of the signature). `InvoiceQr` builds the QR data from an invoice XML, hash, signature and certificate.
- Invoice hash: BR-KSA-26 removals, C14N 1.1, SHA-256. Hashes of the two sample invoices equal the SDK `-generateHash` output.
- Signing: XAdES signature block inserted into the UBL invoice (secp256k1). SignatureValue is ECDSA SHA-256 over the 32 invoice-hash bytes, SignedProperties digest and certificate digest are Base64 of the hex SHA-256, issuer name uses `, ` separators. Simplified (0200000) output passes SDK `-validate` including the signature and QR stages; standard (0100000) output passes the SDK stages that apply to it (XSD, EN, KSA, PIH).
- CSR: secp256k1 PKCS#10 generation for the sandbox, simulation and production templates. Subject and extension-request encodings are byte-identical to SDK `-csr` output for the SDK example configuration (production and `-nonprod`).
- QR verifier: `QrVerifier.verifyQr` checks a QR code against a signed invoice XML for a given `QrLayout` (see Verify a QR code).
- API client: `FatooraClient` for compliance CSID, compliance check, production CSID, renewal, reporting and clearance. Not run against any ZATCA endpoint.
- Spring Boot starter: `zatca-kotlin-spring-boot-starter` (Spring Boot 4.2.0).

Not implemented: UBL invoice model/builder, schema or Schematron validation.

## Kotlin example

```kotlin
import io.github.zatcakotlin.api.Credentials
import io.github.zatcakotlin.api.Environment
import io.github.zatcakotlin.api.FatooraClient
import io.github.zatcakotlin.api.InvoiceSubmission
import io.github.zatcakotlin.sign.InvoiceSigner
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.UUID

fun report(
    invoiceXml: ByteArray,
    key: PrivateKey,
    certificate: X509Certificate,
    credentials: Credentials,
) {
    val signed = InvoiceSigner.sign(invoiceXml, key, certificate)
    val client = FatooraClient(Environment.SANDBOX)
    client.reportInvoice(
        credentials,
        InvoiceSubmission(
            invoiceHash = java.util.Base64.getEncoder().encodeToString(signed.invoiceHash),
            uuid = UUID.randomUUID().toString(),
            invoiceXml = signed.xml.toByteArray(),
        ),
    )
}
```

## Spring Boot example

Add the starter, then configure `application.yml`:

```yaml
zatca:
  environment: sandbox
  credentials:
    production:
      binary-security-token: ${ZATCA_TOKEN}
      secret: ${ZATCA_SECRET}
  signing:
    private-key-location: file:/etc/zatca/key.pem
    certificate-location: file:/etc/zatca/cert.pem
```

```kotlin
@Service
class InvoiceService(
    private val signer: ZatcaInvoiceSigner,
    private val client: FatooraClient,
    private val properties: ZatcaProperties,
) {
    fun submit(xml: ByteArray, uuid: String) {
        val signed = signer.sign(xml)
        client.reportInvoice(
            properties.productionCredentials()!!,
            InvoiceSubmission(Base64.getEncoder().encodeToString(signed.invoiceHash), uuid, signed.xml.toByteArray()),
        )
    }
}
```

- `FatooraClient` is always created. `ZatcaInvoiceSigner` is created only when both signing locations are set.
- Both beans are `@ConditionalOnMissingBean`; define your own to override.
- `zatca.qr-layout` (`standard` by default, or `sdk-3-0-8`, which only the offline SDK 3.0.8 validator accepts) selects the QR layout.
- Other properties: `zatca.base-url`, `zatca.language`, `zatca.connect-timeout`, `zatca.timeout`, `zatca.credentials.compliance.*`.
- Key and certificate files may be PEM or bare Base64.

## MCP server and REST API

`zatca-kotlin-mcp` is a runnable app built on the library. It is not published to Maven Central; build it from this repository. One program, four modes:

- `stdio`: MCP over stdin/stdout, for Claude Code, Claude Desktop, Cursor and other MCP clients (default).
- `mcp-http`: MCP over Streamable HTTP at `/mcp`.
- `rest`: plain JSON REST API under `/api/v1`, for non-JVM stacks.
- `serve`: `mcp-http` and `rest` on one port.

Options: `--host` (default `127.0.0.1`) and `--port` (default `8080`), or `ZATCA_MCP_HOST` and `ZATCA_MCP_PORT`.

### Build

JDK 21:

```
./gradlew :zatca-kotlin-mcp:installDist
zatca-kotlin-mcp/build/install/zatca-kotlin-mcp/bin/zatca-kotlin-mcp stdio
```

Docker (the image runs as a non-root user on a JRE 21 base; the default command is `serve`). The published image is `ghcr.io/abdalrahmanalqaroot/zatca-kotlin-mcp:0.2.0`:

```
docker run --rm -p 8080:8080 ghcr.io/abdalrahmanalqaroot/zatca-kotlin-mcp:0.2.0
docker run -i --rm ghcr.io/abdalrahmanalqaroot/zatca-kotlin-mcp:0.2.0 stdio
```

Image 0.2.0 bundles library 0.2.0 and the MCP server from main, which adds `verify_qr`.

Building the image from source instead:

```
docker build -f zatca-kotlin-mcp/Dockerfile -t zatca-kotlin-mcp .
docker run --rm -p 8080:8080 zatca-kotlin-mcp
docker run -i --rm zatca-kotlin-mcp stdio
```

### Use with Claude Code

```
claude mcp add zatca -- /path/to/zatca-kotlin-mcp/build/install/zatca-kotlin-mcp/bin/zatca-kotlin-mcp stdio
claude mcp add zatca -- docker run -i --rm ghcr.io/abdalrahmanalqaroot/zatca-kotlin-mcp:0.2.0 stdio
claude mcp add --transport http zatca http://127.0.0.1:8080/mcp
claude mcp add --transport http zatca http://127.0.0.1:8080/mcp --header "X-Api-Key: <your key>"
```

### Use with Claude Desktop

Add to `claude_desktop_config.json`:

```json
{
  "mcpServers": {
    "zatca": {
      "command": "docker",
      "args": ["run", "-i", "--rm", "ghcr.io/abdalrahmanalqaroot/zatca-kotlin-mcp:0.2.0", "stdio"]
    }
  }
}
```

### Tools and endpoints

Every tool is an MCP tool and a REST endpoint (`POST /api/v1/<path>`, JSON body, JSON result). `GET /api/v1/tools` lists them, `GET /health` reports liveness.

- `generate_csr` (`csr`): CSR and private key from EGS configuration.
- `compute_invoice_hash` (`invoice-hash`): BR-KSA-26 invoice hash, Base64 and hex.
- `sign_invoice` (`sign`): XAdES signature and QR, with `qrLayout` `STANDARD` (default) or `SDK_3_0_8`.
- `build_qr` (`qr/build`) and `decode_qr` (`qr/decode`): QR TLV.
- `verify_qr` (`qr/verify`): checks a QR against its invoice (tags 1 to 5, invoice hash, signature, public key and certificate tags) and returns every check with its tag and a reason for each failure. `qrBase64` is optional: when absent the QR is read from the invoice's `cac:AdditionalDocumentReference` with `cbc:ID` `QR`; with neither the tool errors. Takes `qrLayout` (`STANDARD` default, or `SDK_3_0_8`); the result has `valid`, `qrLayout`, `checks` and `failureCount`.
- `decode_qr` and `build_qr`: when the payload does not fit the chosen `qrLayout`, the tool error names the layout that does fit, for example "retry with qrLayout=SDK_3_0_8".
- `fatoora_compliance_csid` (`fatoora/compliance-csid`), `fatoora_check_compliance_invoice` (`fatoora/compliance-check`), `fatoora_production_csid` (`fatoora/production-csid`), `fatoora_report_invoice` (`fatoora/report`), `fatoora_clear_invoice` (`fatoora/clear`).

Invoices go in as `invoiceXml` (plain text) or `invoiceXmlBase64`. Errors are JSON `{"error": {"type", "message", ...}}`; the REST API answers 400 for bad input, 401 for upstream credential errors, 422 for Fatoora validation failures and 502 for upstream or network failures. MCP tool errors carry the same JSON with `isError` set.

### Environment and credentials

- `environment` in a request: `sandbox` (developer portal), `simulation` or `production`. Default from `ZATCA_ENVIRONMENT`, then `sandbox`.
- Credentials (`binarySecurityToken`, `secret`) and `otp` come from the request, or from `ZATCA_BINARY_SECURITY_TOKEN`, `ZATCA_SECRET` and `ZATCA_OTP`. The app does not write them to disk or log them. Keys and certificates sent to `sign_invoice` are used in memory only.
- `ZATCA_BASE_URL` overrides the Fatoora base URL for the whole process (it cannot be set per request).
- `ZATCA_MCP_API_KEY`: when set, `/mcp` and `/api/v1` require an `X-Api-Key` header with that value. Set it whenever the port is reachable by anyone else.
- `ZATCA_MCP_ALLOWED_HOSTS`: comma-separated `Host` header names accepted by `/mcp` (the default is `localhost`, `127.0.0.1` and `[::1]`).

### curl

```
curl -s -X POST http://127.0.0.1:8080/api/v1/invoice-hash \
  -H 'Content-Type: application/json' \
  -d '{"invoiceXml": "<Invoice xmlns=\"urn:oasis:names:specification:ubl:schema:xsd:Invoice-2\"/>"}'

curl -s -X POST http://127.0.0.1:8080/api/v1/csr \
  -H 'Content-Type: application/json' \
  -d '{"environment": "sandbox", "commonName": "TST-Test", "organizationName": "Test Organization", "organizationUnitName": "Test Branch", "vatNumber": "399999999900003", "solutionName": "TestSolution", "model": "TestModel", "serialNumber": "unit-0001", "registeredAddress": "Test Street Riyadh", "businessCategory": "Testing"}'

curl -s -X POST http://127.0.0.1:8080/api/v1/qr/verify \
  -H 'Content-Type: application/json' \
  -d '{"invoiceXml": "<signed invoice XML with its embedded QR>", "qrLayout": "STANDARD"}'

curl -s -X POST http://127.0.0.1:8080/api/v1/fatoora/compliance-csid \
  -H 'Content-Type: application/json' \
  -d '{"environment": "sandbox", "csrBase64": "<csrBase64 from the previous call>", "otp": "123456"}'
```

### Tests

`./gradlew build` runs the unit tests: MCP protocol (initialize, tools/list, tools/call, including `verify_qr` on signed, tampered and layout-mismatched invoices, over the SDK's in-process stdio transports), a Streamable HTTP session (the SDK client transport against a live local server: initialize, tools/list, tools/call), REST, and a smoke test that launches the built app and exchanges JSON-RPC lines. `./gradlew :zatca-kotlin-mcp:sandboxTest` is opt-in: it runs the CSR, compliance CSID, compliance check, production CSID and reporting flow through the REST API against the ZATCA developer-portal sandbox with dummy data and OTP `123456`.

## Verify a QR code

```kotlin
val result = QrVerifier.verifyQr(qrBase64, signedInvoiceXml, QrLayout.STANDARD)
if (!result.valid) result.failures.forEach { println("tag ${it.tag}: ${it.reason}") }
```

- Checks tags 1-5 against the invoice, tag 6 against the invoice hash, and the signature, public key and (simplified invoices) certificate signature tags for the chosen layout.
- Returns per-tag results and never throws on bad input.

## Validation status

- Checked with ZATCA SDK 3.0.8 (`zatca-envoice-sdk-203`) on JDK 11 using a throwaway secp256k1 key and certificate. On JDK 17 the SDK reports `wrong signature Value` for its own output, so run it on JDK 11.
- Golden tests in `src/test/resources/golden` hold SDK-generated values: invoice hashes, a signed invoice per type, the QR, and CSRs. They check the invoice hash, SignatureValue verification over the hash bytes, the SignedProperties digest, the certificate digest, the issuer name, the QR bytes and the CSR attribute encodings against those values. ECDSA signatures are random, so signatures are compared by verification and structure.
- SDK `-validate` on this library's signed simplified and standard sample invoices: GLOBAL VALIDATION RESULT = PASSED.
- The SDK runs the QR and signature stages only for simplified invoices; the standard invoice signature was verified with `openssl dgst -sha256 -verify`.
- The public SDK 3.0.8 download validates only the `SDK_3_0_8` QR layout; use `QrLayout.SDK_3_0_8` (or `zatca.qr-layout=sdk-3-0-8`) to check output with it. The SDK rejects a `STANDARD` QR with BR-CL-KSA-14 (QR longer than 500 characters; the test invoices give 524 characters against 388 for `SDK_3_0_8`).
- Verified against the ZATCA developer-portal sandbox: the `STANDARD` QR layout is accepted by the compliance, reporting and clearance endpoints, and the `SDK_3_0_8` layout is rejected with 400 (the API reads tags 7, 8 and 9 as signature, public key and certificate signature). `STANDARD` is the default and the layout to use against the live API. The sandbox check is the opt-in `sandboxTest` Gradle task.

## Relationship to the official SDK

ZATCA publishes its own SDK (a Java CLI distributed through its portal). This library is independent and is not a replacement for it. Use the official SDK to confirm conformance.

## Build

JDK 21: `./gradlew build`

## FAQ

Search terms: الفوترة الإلكترونية فاتورة

### Is there a Kotlin library for ZATCA Phase 2 e-invoicing?
Yes. `zatca-kotlin` covers invoice hash, XAdES signing, QR, CSR and a Fatoora API client, published on Maven Central as `io.github.abdalrahmanalqaroot:zatca-kotlin:0.2.0`. It is unofficial and early (0.2.0), so validate with ZATCA's official SDK (see Validation status).

### How do I sign a ZATCA invoice and report it in Kotlin?
Call `InvoiceSigner.sign(invoiceXml, key, certificate)`, then `FatooraClient(Environment.SANDBOX).reportInvoice(credentials, InvoiceSubmission(...))`. See the Kotlin example.

### How do I use it from Java or Spring Boot?
Add `zatca-kotlin-spring-boot-starter` (Spring Boot 4.2.0) and set the `zatca.*` properties in `application.yml`; it provides `FatooraClient` and `ZatcaInvoiceSigner` beans. The README examples are Kotlin; it is a JVM library, and non-JVM stacks can use the REST API instead.

### Can an AI assistant call it through MCP?
Yes. `zatca-kotlin-mcp` is an MCP server (stdio or Streamable HTTP at `/mcp`) for Claude Code, Claude Desktop, Cursor and other MCP clients, with tools such as `compute_invoice_hash`, `sign_invoice` and `verify_qr`. It is not on Maven Central; build it or use `ghcr.io/abdalrahmanalqaroot/zatca-kotlin-mcp:0.2.0`.

### Which QR layout should I use, STANDARD or SDK_3_0_8?
Use `QrLayout.STANDARD` (the default) for real submissions; the ZATCA sandbox accepts it. `SDK_3_0_8` exists only to check output with the offline SDK 3.0.8 validator, and the API rejects it.

### How does this compare to ZATCA's official SDK?
The official SDK is a Java CLI distributed through ZATCA's portal. This library is independent and not a replacement; use the official SDK to confirm conformance.

## Licence

Apache-2.0.
