package com.example.taskertorch

import android.annotation.SuppressLint
import android.content.Context
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetSocketAddress
import java.security.KeyFactory
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * This phone's identity towards the TV: one certificate, made the first time and then kept.
 * The TV remembers it after pairing, so it must never change.
 */
object TvCertificate {
    private const val KEY_FILE = "tv_client_key.der"
    private const val CERT_FILE = "tv_client_cert.der"
    private val PASSWORD = "aquire".toCharArray()

    class Identity(val privateKey: PrivateKey, val certificate: X509Certificate)

    @Synchronized
    fun load(context: Context): Identity {
        val keyFile = File(context.filesDir, KEY_FILE)
        val certFile = File(context.filesDir, CERT_FILE)

        if (!keyFile.exists() || !certFile.exists()) {
            val made = SelfSignedCert.generate("Aquire")
            keyFile.writeBytes(made.keyPair.private.encoded)
            certFile.writeBytes(made.certificate.encoded)
            return Identity(made.keyPair.private, made.certificate)
        }

        val key = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certFile.readBytes())) as X509Certificate
        return Identity(key, cert)
    }

    /**
     * The TV's own certificate is self-signed, so it cannot be checked the normal way.
     * Trust comes from the pairing code instead (the code is mixed with both certificates).
     */
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private object AcceptTvCertificate : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {}
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    /** Opens a secure connection to the TV, showing this phone's certificate. Call from a background thread. */
    fun connect(context: Context, host: String, port: Int, timeoutMs: Int = 5000): SSLSocket {
        val identity = load(context)

        val keyStore = KeyStore.getInstance("PKCS12")
        keyStore.load(null, null)
        keyStore.setKeyEntry(
            "client", identity.privateKey, PASSWORD, arrayOf<Certificate>(identity.certificate)
        )
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(keyStore, PASSWORD) }
            .keyManagers

        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(keyManagers, arrayOf<TrustManager>(AcceptTvCertificate), null)

        val socket = sslContext.socketFactory.createSocket() as SSLSocket
        try {
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.soTimeout = timeoutMs
            socket.startHandshake()
        } catch (e: Exception) {
            try {
                socket.close()
            } catch (_: Exception) {
            }
            throw e
        }
        return socket
    }
}
