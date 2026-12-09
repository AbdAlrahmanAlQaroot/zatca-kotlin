package io.github.zatcakotlin.qr

import io.github.zatcakotlin.hash.InvoiceHash
import io.github.zatcakotlin.sign.Secp256k1
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERSequence
import org.w3c.dom.Element
import java.math.BigDecimal
import java.math.BigInteger
import java.security.MessageDigest
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.util.Base64

public data class QrCheck(
    val tag: Int,
    val name: String,
    val passed: Boolean,
    val reason: String,
)

public data class QrVerification(val checks: List<QrCheck>) {
    val valid: Boolean get() = checks.isNotEmpty() && checks.all { it.passed }

    val failures: List<QrCheck> get() = checks.filterNot { it.passed }
}

public object QrVerifier {
    private const val DS_NS = "http://www.w3.org/2000/09/xmldsig#"
    private const val CBC_NS = "urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2"
    private val ZONE_SUFFIX = Regex("(Z|[+-]\\d{2}:?\\d{2})$")

    private val names = mapOf(
        1 to "seller name",
        2 to "VAT registration number",
        3 to "timestamp",
        4 to "invoice total",
        5 to "VAT total",
        6 to "invoice hash",
        7 to "tag 7",
        8 to "tag 8",
        9 to "tag 9",
    )

    public fun verifyQr(
        qrBase64: String,
        invoiceXml: ByteArray,
        layout: QrLayout = QrLayout.STANDARD,
    ): QrVerification {
        val fields = try {
            QrTlv.decodeFields(Base64.getDecoder().decode(qrBase64.filterNot { it.isWhitespace() }))
        } catch (e: Exception) {
            return fail(0, "QR payload", "cannot decode the QR payload: ${e.message}")
        }
        val basic = try {
            InvoiceQr.basicFields(invoiceXml)
        } catch (e: Exception) {
            return fail(0, "invoice", "cannot read the invoice fields: ${e.message}")
        }
        val hash = try {
            InvoiceHash.digest(invoiceXml)
        } catch (e: Exception) {
            return fail(0, "invoice", "cannot compute the invoice hash: ${e.message}")
        }
        val certificate = embeddedCertificate(invoiceXml)
        val simplified = isSimplified(invoiceXml)

        val checks = mutableListOf<QrCheck>()
        checks += text(fields, 1, basic.sellerName)
        checks += text(fields, 2, basic.vatNumber)
        checks += timestamp(fields, basic.timestamp)
        checks += amount(fields, 4, basic.invoiceTotal)
        checks += amount(fields, 5, basic.vatTotal)
        checks += hashCheck(fields, hash)
        checks += when (layout) {
            QrLayout.STANDARD -> standard(fields, hash, certificate, simplified)
            QrLayout.SDK_3_0_8 -> sdk(fields, hash, certificate)
        }
        return QrVerification(checks)
    }

    private fun fail(tag: Int, name: String, reason: String) = QrVerification(listOf(QrCheck(tag, name, false, reason)))

    private fun check(tag: Int, passed: Boolean, reason: String, name: String = names.getValue(tag)) =
        QrCheck(tag, name, passed, reason)

    private fun text(fields: Map<Int, ByteArray>, tag: Int, expected: String): QrCheck {
        val actual = fields[tag]?.toString(Charsets.UTF_8) ?: return check(tag, false, "missing tag $tag")
        return if (actual == expected) check(tag, true, "matches the invoice")
        else check(tag, false, "QR has \"$actual\" but the invoice has \"$expected\"")
    }

    private fun timestamp(fields: Map<Int, ByteArray>, expected: String): QrCheck {
        val actual = fields[3]?.toString(Charsets.UTF_8) ?: return check(3, false, "missing tag 3")
        return if (actual.replace(ZONE_SUFFIX, "") == expected.replace(ZONE_SUFFIX, "")) check(3, true, "matches the invoice")
        else check(3, false, "QR has \"$actual\" but the invoice has \"$expected\"")
    }

    private fun amount(fields: Map<Int, ByteArray>, tag: Int, expected: String): QrCheck {
        val actual = fields[tag]?.toString(Charsets.UTF_8) ?: return check(tag, false, "missing tag $tag")
        val same = actual == expected || runCatching { BigDecimal(actual).compareTo(BigDecimal(expected)) == 0 }.getOrDefault(false)
        return if (same) check(tag, true, "matches the invoice")
        else check(tag, false, "QR has \"$actual\" but the invoice has \"$expected\"")
    }

    private fun hashCheck(fields: Map<Int, ByteArray>, hash: ByteArray): QrCheck {
        val raw = fields[6] ?: return check(6, false, "missing tag 6")
        val decoded = runCatching { Base64.getDecoder().decode(raw) }.getOrNull()
            ?: return check(6, false, "tag 6 is not Base64 text")
        return if (MessageDigest.isEqual(decoded, hash)) check(6, true, "equals the invoice hash")
        else check(6, false, "does not equal the invoice hash")
    }

    private fun standard(
        fields: Map<Int, ByteArray>,
        hash: ByteArray,
        certificate: X509Certificate?,
        simplified: Boolean,
    ): List<QrCheck> {
        val key = publicKey(fields[8])
        val tag8 = when {
            fields[8] == null -> check(8, false, "missing tag 8", "public key")
            key == null -> check(8, false, "tag 8 is not a valid EC public key", "public key")
            certificate == null -> check(8, true, "valid EC public key (invoice has no embedded certificate to compare)", "public key")
            certificate.publicKey.encoded.contentEquals(key.encoded) -> check(8, true, "equals the embedded certificate public key", "public key")
            else -> check(8, false, "differs from the embedded certificate public key", "public key")
        }
        val tag7 = run {
            val raw = fields[7] ?: return@run check(7, false, "missing tag 7", "signature")
            val der = runCatching { Base64.getDecoder().decode(raw) }.getOrNull()
                ?: return@run check(7, false, "tag 7 is not Base64 text", "signature")
            if (key == null) return@run check(7, false, "cannot verify without a valid tag 8 public key", "signature")
            if (verify(key, hash, der)) check(7, true, "valid ECDSA signature over the invoice hash", "signature")
            else check(7, false, "ECDSA signature over the invoice hash does not verify", "signature")
        }
        val tag9 = tag9(fields[9], certificate, simplified)
        return listOf(tag7, tag8, tag9)
    }

    private fun tag9(value: ByteArray?, certificate: X509Certificate?, simplified: Boolean): QrCheck {
        val name = "certificate signature"
        if (!simplified) {
            return if (value == null) check(9, true, "not required for standard invoices", name)
            else check(9, true, "present on a standard invoice (not required)", name)
        }
        if (value == null) return check(9, false, "missing tag 9 on a simplified invoice", name)
        if (certificate == null) return check(9, false, "invoice has no embedded certificate to compare", name)
        return if (MessageDigest.isEqual(value, certificate.signature)) check(9, true, "equals the embedded certificate signature", name)
        else check(9, false, "differs from the embedded certificate signature", name)
    }

    private fun sdk(fields: Map<Int, ByteArray>, hash: ByteArray, certificate: X509Certificate?): List<QrCheck> {
        val key = publicKey(fields[7])
        val tag7 = when {
            fields[7] == null -> check(7, false, "missing tag 7", "public key")
            key == null -> check(7, false, "tag 7 is not a valid EC public key", "public key")
            certificate == null -> check(7, true, "valid EC public key (invoice has no embedded certificate to compare)", "public key")
            certificate.publicKey.encoded.contentEquals(key.encoded) -> check(7, true, "equals the embedded certificate public key", "public key")
            else -> check(7, false, "differs from the embedded certificate public key", "public key")
        }
        val r = fields[8]
        val s = fields[9]
        val tag8 = when {
            r == null -> check(8, false, "missing tag 8", "signature R")
            s == null -> check(8, false, "cannot verify without tag 9", "signature R")
            key == null -> check(8, false, "cannot verify without a valid tag 7 public key", "signature R")
            else -> {
                val der = runCatching {
                    DERSequence(arrayOf(ASN1Integer(BigInteger(r)), ASN1Integer(BigInteger(s)))).encoded
                }.getOrNull()
                if (der != null && verify(key, hash, der)) check(8, true, "R and S form a valid ECDSA signature over the invoice hash", "signature R")
                else check(8, false, "R and S do not form a valid ECDSA signature over the invoice hash", "signature R")
            }
        }
        val tag9 = if (s == null) check(9, false, "missing tag 9", "signature S")
        else check(9, tag8.passed, if (tag8.passed) "verified together with tag 8" else "not verified, see tag 8", "signature S")
        return listOf(tag7, tag8, tag9)
    }

    private fun verify(key: PublicKey, hash: ByteArray, der: ByteArray): Boolean = try {
        Secp256k1.verifyDigest(key, MessageDigest.getInstance("SHA-256").digest(hash), der)
    } catch (e: Exception) {
        false
    }

    private fun publicKey(spki: ByteArray?): PublicKey? =
        if (spki == null) null else runCatching { Secp256k1.publicKeyFromSpki(spki) }.getOrNull()

    private fun embeddedCertificate(invoiceXml: ByteArray): X509Certificate? = try {
        val doc = InvoiceHash.parse(invoiceXml)
        val node = doc.getElementsByTagNameNS(DS_NS, "X509Certificate").item(0)
        val text = node?.textContent?.filterNot { it.isWhitespace() }
        if (text.isNullOrEmpty()) null else Secp256k1.certificateFromDer(Base64.getDecoder().decode(text))
    } catch (e: Exception) {
        null
    }

    private fun isSimplified(invoiceXml: ByteArray): Boolean = try {
        val doc = InvoiceHash.parse(invoiceXml)
        val list = doc.getElementsByTagNameNS(CBC_NS, "InvoiceTypeCode")
        list.length > 0 && (list.item(0) as Element).getAttribute("name").startsWith("02")
    } catch (e: Exception) {
        false
    }
}
