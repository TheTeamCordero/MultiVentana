package com.multiventana.data.adb

import android.content.Context
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec

/** Clave RSA + certificado propios de esta app; se crean una vez y quedan en el almacenamiento privado. */
class AdbKeyStore(ctx: Context) {
    private val keyFile = File(ctx.filesDir, "adb_key.pk8")
    private val certFile = File(ctx.filesDir, "adb_cert.der")

    fun load(): Pair<PrivateKey, Certificate> {
        if (keyFile.exists() && certFile.exists()) {
            runCatching { return read() }
        }
        return generate()
    }

    private fun read(): Pair<PrivateKey, Certificate> {
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
        val cert = certFile.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        return key to cert
    }

    private fun generate(): Pair<PrivateKey, Certificate> {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(KEY_BITS) }.generateKeyPair()
        val cert = SelfSignedCert.create(pair, "MultiVentana")
        keyFile.writeBytes(pair.private.encoded)
        certFile.writeBytes(cert.encoded)
        return pair.private to cert
    }

    private companion object {
        const val KEY_BITS = 2048
    }
}
