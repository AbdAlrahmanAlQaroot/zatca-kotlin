package io.github.zatcakotlin.spring

import io.github.zatcakotlin.qr.QrLayout
import io.github.zatcakotlin.sign.InvoiceSigner
import io.github.zatcakotlin.sign.SignedInvoice
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.time.Instant

public class ZatcaInvoiceSigner(
    private val privateKey: PrivateKey,
    public val certificate: X509Certificate,
    private val qrLayout: QrLayout = QrLayout.STANDARD,
) {
    public fun sign(invoiceXml: ByteArray, signingTime: Instant = Instant.now()): SignedInvoice =
        InvoiceSigner.sign(invoiceXml, privateKey, certificate, signingTime, qrLayout)
}
