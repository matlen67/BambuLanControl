package de.matlen.bambulancontrol

import android.content.Context
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.SSLSocket
import javax.net.ssl.SNIHostName
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

object PrinterTls {
    fun factory(context: Context, serial: String): SSLSocketFactory {
        val anchors = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null) }
        context.resources.openRawResource(R.raw.bbl_ca).use { input ->
            CertificateFactory.getInstance("X.509").generateCertificates(input).forEachIndexed { index, cert ->
                anchors.setCertificateEntry("bbl-$index", cert)
            }
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(anchors)
        val delegate = tmf.trustManagers.filterIsInstance<X509TrustManager>().single()
        val manager = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = delegate.acceptedIssuers
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
                delegate.checkClientTrusted(chain, authType)

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                delegate.checkServerTrusted(chain, authType)
                val leaf = chain.firstOrNull() ?: throw CertificateException("Missing certificate")
                val cn = leaf.subjectX500Principal.name.split(',').firstOrNull { it.startsWith("CN=") }
                    ?.removePrefix("CN=")
                if (cn != serial) throw CertificateException("Printer serial and certificate do not match")
            }
        }
        val factory = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(manager), null)
        }.socketFactory
        // Bambu certificates identify the serial, not the LAN IP. Supply it as SNI
        // for either service, while the trust manager still verifies the actual certificate.
        return object : SSLSocketFactory() {
            private fun configure(socket: Socket): Socket {
                val ssl = socket as SSLSocket
                ssl.sslParameters = ssl.sslParameters.apply { serverNames = listOf(SNIHostName(serial)) }
                return ssl
            }
            override fun getDefaultCipherSuites(): Array<String> = factory.defaultCipherSuites
            override fun getSupportedCipherSuites(): Array<String> = factory.supportedCipherSuites
            override fun createSocket(): Socket = configure(factory.createSocket())
            override fun createSocket(host: String, port: Int): Socket = configure(factory.createSocket(host, port))
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
                configure(factory.createSocket(host, port, localHost, localPort))
            override fun createSocket(host: InetAddress, port: Int): Socket = configure(factory.createSocket(host, port))
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
                configure(factory.createSocket(address, port, localAddress, localPort))
            override fun createSocket(socket: Socket, host: String, port: Int, autoClose: Boolean): Socket =
                configure(factory.createSocket(socket, serial, port, autoClose))
        }
    }
}
