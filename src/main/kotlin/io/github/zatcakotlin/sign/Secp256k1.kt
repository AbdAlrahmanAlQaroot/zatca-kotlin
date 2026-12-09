package io.github.zatcakotlin.sign

import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.io.ByteArrayInputStream
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

public object Secp256k1 {
    private val provider = BouncyCastleProvider()

    public fun generateKeyPair(): KeyPair {
        val generator = KeyPairGenerator.getInstance("EC", provider)
        generator.initialize(ECGenParameterSpec("secp256k1"))
        return generator.generateKeyPair()
    }

    public fun privateKeyFromPkcs8(der: ByteArray): PrivateKey =
        KeyFactory.getInstance("EC", provider).generatePrivate(PKCS8EncodedKeySpec(der))

    public fun publicKeyFromSpki(der: ByteArray): PublicKey =
        KeyFactory.getInstance("EC", provider).generatePublic(X509EncodedKeySpec(der))

    public fun signDigest(privateKey: PrivateKey, sha256Digest: ByteArray): ByteArray {
        require(sha256Digest.size == 32) { "digest must be 32 bytes" }
        val signature = Signature.getInstance("NONEwithECDSA", provider)
        signature.initSign(privateKey)
        signature.update(sha256Digest)
        return signature.sign()
    }

    public fun verifyDigest(publicKey: PublicKey, sha256Digest: ByteArray, derSignature: ByteArray): Boolean {
        val signature = Signature.getInstance("NONEwithECDSA", provider)
        signature.initVerify(publicKey)
        signature.update(sha256Digest)
        return signature.verify(derSignature)
    }

    public fun publicKeySpki(publicKey: PublicKey): ByteArray = publicKey.encoded

    public fun certificateFromDer(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509", provider).generateCertificate(ByteArrayInputStream(der)) as X509Certificate
}
