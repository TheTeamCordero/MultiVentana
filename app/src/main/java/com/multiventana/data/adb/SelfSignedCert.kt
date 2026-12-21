package com.multiventana.data.adb

import java.io.ByteArrayInputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.Signature
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Certificado X.509 autofirmado construido en DER a mano (sin BouncyCastle):
 * ADB solo necesita una clave RSA y un certificado que la contenga.
 */
object SelfSignedCert {
    private const val SHA256_RSA = "1.2.840.113549.1.1.11"
    private const val COMMON_NAME = "2.5.4.3"
    private const val DAY_MS = 86_400_000L
    private const val YEARS_VALID = 25

    fun create(pair: KeyPair, commonName: String, now: Date = Date()): Certificate {
        val sigAlg = Der.seq(Der.oid(SHA256_RSA), Der.nul())
        val name = Der.seq(Der.set(Der.seq(Der.oid(COMMON_NAME), Der.utf8(commonName))))
        val validity = Der.seq(
            Der.time(Date(now.time - DAY_MS)),
            Der.time(Date(now.time + YEARS_VALID * 365L * DAY_MS)),
        )
        val tbs = Der.seq(
            Der.tlv(0xA0, Der.integer(BigInteger.valueOf(2))), // versión 3
            Der.integer(BigInteger.valueOf(now.time).abs().add(BigInteger.ONE)),
            sigAlg,
            name,
            validity,
            name,
            pair.public.encoded, // SubjectPublicKeyInfo ya viene en DER
        )
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(pair.private)
            update(tbs)
            sign()
        }
        val cert = Der.seq(tbs, sigAlg, Der.tlv(0x03, byteArrayOf(0) + signature))
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(cert))
    }
}

/** Codificador DER mínimo. */
internal object Der {
    fun tlv(tag: Int, content: ByteArray): ByteArray = byteArrayOf(tag.toByte()) + length(content.size) + content

    private fun length(n: Int): ByteArray = when {
        n < 0x80 -> byteArrayOf(n.toByte())
        n < 0x100 -> byteArrayOf(0x81.toByte(), n.toByte())
        else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
    }

    fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })
    fun set(vararg parts: ByteArray) = tlv(0x31, parts.fold(ByteArray(0)) { a, b -> a + b })
    fun integer(v: BigInteger) = tlv(0x02, v.toByteArray())
    fun nul() = byteArrayOf(0x05, 0x00)
    fun utf8(s: String) = tlv(0x0C, s.toByteArray(Charsets.UTF_8))

    fun oid(dotted: String): ByteArray {
        val arcs = dotted.split('.').map { it.toLong() }
        val out = ArrayList<Byte>()
        out += (arcs[0] * 40 + arcs[1]).toByte()
        for (arc in arcs.drop(2)) {
            val chunks = ArrayList<Int>()
            var v = arc
            do {
                chunks += (v and 0x7F).toInt()
                v = v shr 7
            } while (v > 0)
            for (i in chunks.indices.reversed()) out += (chunks[i] or if (i > 0) 0x80 else 0).toByte()
        }
        return tlv(0x06, out.toByteArray())
    }

    /** UTCTime hasta 2049; GeneralizedTime desde 2050 (regla de X.509). */
    fun time(d: Date): ByteArray {
        val year = SimpleDateFormat("yyyy", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(d).toInt()
        val generalized = year >= 2050
        val fmt = SimpleDateFormat(if (generalized) "yyyyMMddHHmmss'Z'" else "yyMMddHHmmss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
        return tlv(if (generalized) 0x18 else 0x17, fmt.format(d).toByteArray(Charsets.US_ASCII))
    }
}
