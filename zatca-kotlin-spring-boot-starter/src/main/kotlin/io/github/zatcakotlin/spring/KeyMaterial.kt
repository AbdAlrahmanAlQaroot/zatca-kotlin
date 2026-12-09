package io.github.zatcakotlin.spring

import io.github.zatcakotlin.sign.Secp256k1
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.openssl.PEMKeyPair
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter
import java.io.StringReader
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Base64

internal object KeyMaterial {
    private val converter = JcaPEMKeyConverter().setProvider(org.bouncycastle.jce.provider.BouncyCastleProvider())

    fun privateKey(text: String): PrivateKey {
        val trimmed = text.trim()
        val pem = if (trimmed.startsWith("-----")) trimmed else wrap("PRIVATE KEY", trimmed)
        return parsePem(pem) ?: parsePem(wrap("EC PRIVATE KEY", stripArmor(trimmed)))
            ?: throw IllegalArgumentException("Unsupported private key format")
    }

    fun certificate(text: String): X509Certificate {
        var bytes = Base64.getMimeDecoder().decode(stripArmor(text))
        repeat(2) {
            runCatching { return Secp256k1.certificateFromDer(bytes) }
            bytes = Base64.getMimeDecoder().decode(stripArmor(String(bytes, Charsets.US_ASCII)))
        }
        return Secp256k1.certificateFromDer(bytes)
    }

    private fun parsePem(pem: String): PrivateKey? = runCatching {
        when (val parsed = PEMParser(StringReader(pem)).readObject()) {
            is PEMKeyPair -> converter.getKeyPair(parsed).private
            is PrivateKeyInfo -> converter.getPrivateKey(parsed)
            else -> null
        }
    }.getOrNull()

    private fun stripArmor(text: String): String =
        text.lineSequence().filterNot { it.startsWith("-----") }.joinToString("") { it.trim() }

    private fun wrap(label: String, body: String): String =
        "-----BEGIN $label-----\n${body.chunked(64).joinToString("\n")}\n-----END $label-----\n"
}
