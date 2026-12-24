package fr.borne.launcher.sys

import android.content.Context
import android.os.Build
import fr.borne.launcher.BuildConfig
import fr.borne.launcher.R
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class HttpError(val code: Int) : IOException("HTTP $code")

/** Requêtes HTTPS simples. À n'appeler que depuis un fil d'arrière-plan. */
object Http {
    // Les services libres utilisés demandent un nom d'application reconnaissable.
    private val AGENT = "Borne/${BuildConfig.VERSION_NAME} (Android; personal car launcher)"

    private var legacySockets: SSLSocketFactory? = null

    fun init(context: Context) {
        // Les vieux Android ne connaissent pas les autorités de certification actuelles, ni celle de la carte
        // et des trajets (Let's Encrypt, Google), ni celle des adresses (Sectigo).
        if (Build.VERSION.SDK_INT <= 26) {
            legacySockets = runCatching { socketsWithExtraRoots(context) }.getOrNull()
        }
    }

    /** Le transport réel ; les tests y mettent le leur. */
    internal var transport: (String, Int) -> ByteArray = ::fetch

    @Throws(IOException::class)
    fun get(url: String, timeoutMs: Int = 12_000): ByteArray = transport(url, timeoutMs)

    private fun fetch(url: String, timeoutMs: Int): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        if (connection is HttpsURLConnection) legacySockets?.let { connection.sslSocketFactory = it }
        try {
            connection.connectTimeout = timeoutMs
            connection.readTimeout = timeoutMs
            connection.setRequestProperty("User-Agent", AGENT)
            val code = connection.responseCode
            if (code != 200) throw HttpError(code)
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }

    private fun socketsWithExtraRoots(context: Context): SSLSocketFactory {
        val factory = CertificateFactory.getInstance("X.509")
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        listOf(
            R.raw.isrg_root_x1, R.raw.isrg_root_x2, R.raw.gts_root_r1, R.raw.gts_root_r4,
            R.raw.usertrust_rsa, R.raw.sectigo_root_r46,
        ).forEach { id ->
            context.resources.openRawResource(id).use { store.setCertificateEntry("root$id", factory.generateCertificate(it)) }
        }
        val system = trustManager(null)
        val extra = trustManager(store)
        val both = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers + extra.acceptedIssuers
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = system.checkClientTrusted(chain, type)
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) =
                try {
                    system.checkServerTrusted(chain, type)
                } catch (_: CertificateException) {
                    extra.checkServerTrusted(chain, type)
                }
        }
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf(both), null) }.socketFactory
    }

    private fun trustManager(store: KeyStore?): X509TrustManager =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(store) }
            .trustManagers.filterIsInstance<X509TrustManager>().first()
}
