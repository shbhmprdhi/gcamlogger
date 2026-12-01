package io.github.shbhmprdhi.gcamlogger

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

// Pair only with the local device. The identity is stored in private no-backup storage.
object Adb {
    private lateinit var manager: AbsAdbConnectionManager
    private val timers = Executors.newSingleThreadScheduledExecutor()
    @Volatile var verified = false
        private set
    @Synchronized private fun init(context: Context) {
        if (::manager.isInitialized) return
        val dir = File(context.noBackupFilesDir, "adb").apply { mkdirs() }
        val k = File(dir, "identity.pk8")
        val c = File(dir, "identity.der")
        if (!k.exists() || !c.exists()) {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val name = X500Name("CN=GCamLogger")
            val now = System.currentTimeMillis()
            val cert = JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now), Date(now-60000), Date(now+315360000000L), name, pair.public)
                .build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
            k.writeBytes(pair.private.encoded)
            c.writeBytes(cert.encoded)
        }
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(k.readBytes()))
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(c.inputStream().use { java.io.ByteArrayInputStream(it.readBytes()) })
        manager = object : AbsAdbConnectionManager() {
            override fun getPrivateKey(): PrivateKey = key
            override fun getCertificate(): Certificate = cert
            override fun getDeviceName(): String = "GCamLogger"
        }.apply { setApi(Build.VERSION.SDK_INT) }
    }
    fun pair(context: Context, port: Int, code: String): Boolean {
        require(port in 1..65535 && code.matches(Regex("[0-9]{6}")))
        init(context)
        return manager.pair(LocalAdbDiscovery.LOOPBACK, port, code)
    }
    fun connect(context: Context, port: Int): String {
        require(port in 1..65535)
        init(context)
        verified = false
        runCatching { manager.disconnect() }
        check(manager.connect(LocalAdbDiscovery.LOOPBACK, port)) { "ADB connection failed; check the connection port" }
        val result = shell("id")
        check(result.contains("uid=2000(shell)")) { "Shell verification failed: " + result.take(200) }
        verified = true
        return result
    }
    fun disconnect() { verified = false; if (::manager.isInitialized) runCatching { manager.disconnect() } }
    fun shell(command: String, maxBytes: Int = 2_000_000, seconds: Long = 20): String {
        check(::manager.isInitialized) { "Pair and connect first" }
        val stream = try { manager.openStream("shell:" + command) } catch (e: Exception) { verified = false; throw e }
        val timedOut = java.util.concurrent.atomic.AtomicBoolean(false)
        val timeout = timers.schedule({ timedOut.set(true); runCatching { stream.close() } }, seconds, TimeUnit.SECONDS)
        try {
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            val input = stream.openInputStream()
            while (out.size() < maxBytes) {
                val n = input.read(buf, 0, minOf(buf.size, maxBytes-out.size()))
                if (n < 0) break
                if (n > 0) out.write(buf, 0, n)
            }
            return out.toString("UTF-8") + when { timedOut.get() -> "\n[TIMEOUT: PARTIAL OUTPUT]"; out.size() >= maxBytes -> "\n[OUTPUT LIMIT]"; else -> "" }
        } finally { timeout.cancel(false); runCatching { stream.close() } }
    }
}
