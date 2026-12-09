# zatca-kotlin

Kotlin library for ZATCA (Saudi Arabia) e-invoicing. Unofficial: written from the public specifications. Validate everything with ZATCA's official SDK before relying on it.

Status: pre-release, `0.1.0`. The API will change. Conformance is checked against ZATCA SDK 3.0.8 and the ZATCA developer-portal sandbox (see Validation status).

## Installation

Gradle (Kotlin DSL):

```kotlin
dependencies {
    implementation("io.github.abdalrahmanalqaroot:zatca-kotlin:0.1.0")
    implementation("io.github.abdalrahmanalqaroot:zatca-kotlin-spring-boot-starter:0.1.0")
}
```

Maven:

```xml
<dependency>
    <groupId>io.github.abdalrahmanalqaroot</groupId>
    <artifactId>zatca-kotlin</artifactId>
    <version>0.1.0</version>
</dependency>
<dependency>
    <groupId>io.github.abdalrahmanalqaroot</groupId>
    <artifactId>zatca-kotlin-spring-boot-starter</artifactId>
    <version>0.1.0</version>
</dependency>
```

The starter already depends on the library; declare the library on its own only when not using Spring Boot. The Kotlin package is `io.github.zatcakotlin`.

## What works now

- QR: TLV encode and decode for tags 1 to 9, Base64, selected by `QrLayout`. `STANDARD` (default) follows ZATCA's written Security Features standard: tags 1 to 5 are text, tag 6 is the Base64 text of the invoice hash, tag 7 is the Base64 text of the DER ECDSA signature exactly as written in `ds:SignatureValue`, tag 8 is the public key (SubjectPublicKeyInfo DER), tag 9 is the certificate's signature bytes (DER ECDSA) and is written for simplified invoices only (`InvoiceTypeCode` name starting `02`); standard invoices (`01`) carry tags 1 to 8, as in ZATCA's own cleared invoices. `SDK_3_0_8` exists only to check output with the offline SDK 3.0.8 validator; the live ZATCA API rejects it, so use `STANDARD` for real submissions. It keeps the layout the public SDK 3.0.8 download produces and accepts (tag 7 public key, tags 8 and 9 the R and S integers of the signature). `InvoiceQr` builds the QR data from an invoice XML, hash, signature and certificate.
- Invoice hash: BR-KSA-26 removals, C14N 1.1, SHA-256. Hashes of the two sample invoices equal the SDK `-generateHash` output.
- Signing: XAdES signature block inserted into the UBL invoice (secp256k1). SignatureValue is ECDSA SHA-256 over the 32 invoice-hash bytes, SignedProperties digest and certificate digest are Base64 of the hex SHA-256, issuer name uses `, ` separators. Simplified (0200000) output passes SDK `-validate` including the signature and QR stages; standard (0100000) output passes the SDK stages that apply to it (XSD, EN, KSA, PIH).
- CSR: secp256k1 PKCS#10 generation for the sandbox, simulation and production templates. Subject and extension-request encodings are byte-identical to SDK `-csr` output for the SDK example configuration (production and `-nonprod`).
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

## Licence

Apache-2.0.
