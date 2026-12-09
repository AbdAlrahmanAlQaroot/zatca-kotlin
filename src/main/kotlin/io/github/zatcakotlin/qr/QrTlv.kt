package io.github.zatcakotlin.qr

import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.DERSequence
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.util.Base64

public data class QrData(
    val sellerName: String,
    val vatNumber: String,
    val timestamp: String,
    val invoiceTotal: String,
    val vatTotal: String,
    val invoiceHash: ByteArray? = null,
    val signature: ByteArray? = null,
    val publicKey: ByteArray? = null,
    val certificateSignature: ByteArray? = null,
) {
    init {
        val phase2 = listOf(invoiceHash, signature, publicKey)
        require(phase2.all { it == null } || phase2.all { it != null }) {
            "invoiceHash, signature and publicKey must be provided together"
        }
        invoiceHash?.let { require(it.size == 32) { "invoiceHash must be 32 bytes" } }
    }

    override fun equals(other: Any?): Boolean =
        other is QrData &&
            sellerName == other.sellerName &&
            vatNumber == other.vatNumber &&
            timestamp == other.timestamp &&
            invoiceTotal == other.invoiceTotal &&
            vatTotal == other.vatTotal &&
            invoiceHash.contentEquals(other.invoiceHash) &&
            signature.contentEquals(other.signature) &&
            publicKey.contentEquals(other.publicKey) &&
            certificateSignature.contentEquals(other.certificateSignature)

    override fun hashCode(): Int {
        var result = listOf(sellerName, vatNumber, timestamp, invoiceTotal, vatTotal).hashCode()
        for (b in listOf(invoiceHash, signature, publicKey, certificateSignature)) {
            result = 31 * result + (b?.contentHashCode() ?: 0)
        }
        return result
    }
}

public enum class QrLayout {
    STANDARD,
    SDK_3_0_8,
}

public object QrTlv {
    private const val MAX_LENGTH = 255

    public fun encode(data: QrData, layout: QrLayout = QrLayout.STANDARD): String =
        Base64.getEncoder().encodeToString(encodeBytes(data, layout))

    public fun encodeBytes(data: QrData, layout: QrLayout = QrLayout.STANDARD): ByteArray {
        val out = ByteArrayOutputStream()
        fun put(tag: Int, value: ByteArray) {
            require(value.size <= MAX_LENGTH) { "tag $tag value is ${value.size} bytes, maximum is $MAX_LENGTH" }
            out.write(tag)
            out.write(value.size)
            out.write(value)
        }
        put(1, data.sellerName.toByteArray(Charsets.UTF_8))
        put(2, data.vatNumber.toByteArray(Charsets.UTF_8))
        put(3, timestampFor(data.timestamp, layout).toByteArray(Charsets.UTF_8))
        put(4, data.invoiceTotal.toByteArray(Charsets.UTF_8))
        put(5, data.vatTotal.toByteArray(Charsets.UTF_8))
        data.invoiceHash?.let { put(6, Base64.getEncoder().encode(it)) }
        when (layout) {
            QrLayout.STANDARD -> {
                data.signature?.let { put(7, Base64.getEncoder().encode(it)) }
                data.publicKey?.let { put(8, it) }
                data.certificateSignature?.let { put(9, it) }
            }
            QrLayout.SDK_3_0_8 -> {
                data.publicKey?.let { put(7, it) }
                data.signature?.let {
                    val (r, s) = splitSignature(it)
                    put(8, r)
                    put(9, s)
                }
            }
        }
        return out.toByteArray()
    }

    public fun decode(base64: String, layout: QrLayout = QrLayout.STANDARD): QrData =
        decodeBytes(Base64.getDecoder().decode(base64.filterNot { it.isWhitespace() }), layout)

    public fun decodeBytes(bytes: ByteArray, layout: QrLayout = QrLayout.STANDARD): QrData {
        val fields = decodeFields(bytes)
        fun text(tag: Int): String =
            fields[tag]?.toString(Charsets.UTF_8) ?: throw IllegalArgumentException("missing tag $tag")
        return QrData(
            sellerName = text(1),
            vatNumber = text(2),
            timestamp = text(3),
            invoiceTotal = text(4),
            vatTotal = text(5),
            invoiceHash = fields[6]?.let { Base64.getDecoder().decode(it) },
            signature = when (layout) {
                QrLayout.STANDARD -> fields[7]?.let { Base64.getDecoder().decode(it) }
                QrLayout.SDK_3_0_8 -> joinSignature(fields[8], fields[9])
            },
            publicKey = when (layout) {
                QrLayout.STANDARD -> fields[8]
                QrLayout.SDK_3_0_8 -> fields[7]
            },
            certificateSignature = if (layout == QrLayout.STANDARD) fields[9] else null,
        )
    }

    private val ZONE_SUFFIX = Regex("(Z|[+-]\\d{2}:?\\d{2})$")

    private fun timestampFor(timestamp: String, layout: QrLayout): String =
        if (layout == QrLayout.SDK_3_0_8 && !ZONE_SUFFIX.containsMatchIn(timestamp)) "${timestamp}Z" else timestamp

    private fun splitSignature(der: ByteArray): Pair<ByteArray, ByteArray> {
        val sequence = ASN1Sequence.getInstance(der)
        require(sequence.size() == 2) { "signature must be a DER sequence of two integers" }
        val r = ASN1Integer.getInstance(sequence.getObjectAt(0)).value.toByteArray()
        val s = ASN1Integer.getInstance(sequence.getObjectAt(1)).value.toByteArray()
        return r to s
    }

    private fun joinSignature(r: ByteArray?, s: ByteArray?): ByteArray? {
        require((r == null) == (s == null)) { "tags 8 and 9 must be provided together" }
        if (r == null || s == null) return null
        return DERSequence(arrayOf(ASN1Integer(BigInteger(r)), ASN1Integer(BigInteger(s)))).encoded
    }

    public fun decodeFields(bytes: ByteArray): Map<Int, ByteArray> {
        val result = linkedMapOf<Int, ByteArray>()
        var i = 0
        while (i < bytes.size) {
            require(i + 2 <= bytes.size) { "truncated TLV header at offset $i" }
            val tag = bytes[i].toInt() and 0xFF
            val length = bytes[i + 1].toInt() and 0xFF
            val start = i + 2
            require(start + length <= bytes.size) { "tag $tag declares $length bytes but only ${bytes.size - start} remain" }
            require(tag !in result) { "duplicate tag $tag" }
            result[tag] = bytes.copyOfRange(start, start + length)
            i = start + length
        }
        return result
    }
}
