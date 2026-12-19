package app.netgate

import android.content.Context
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import sun.security.x509.AlgorithmId
import sun.security.x509.CertificateAlgorithmId
import sun.security.x509.CertificateExtensions
import sun.security.x509.CertificateIssuerName
import sun.security.x509.CertificateSerialNumber
import sun.security.x509.CertificateSubjectName
import sun.security.x509.CertificateValidity
import sun.security.x509.CertificateVersion
import sun.security.x509.CertificateX509Key
import sun.security.x509.KeyIdentifier
import sun.security.x509.PrivateKeyUsageExtension
import sun.security.x509.SubjectKeyIdentifierExtension
import sun.security.x509.X500Name
import sun.security.x509.X509CertImpl
import sun.security.x509.X509CertInfo
import java.io.ByteArrayInputStream
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.Random

/** Shared UI state for the ADB connection and the little log on the ADB tab. */
object AdbState {
    var connected by mutableStateOf(false)
    var logText by mutableStateOf("")

    fun log(line: String) {
        logText = (logText + line + "\n").takeLast(6000)
    }
}

/**
 * The ONLY file that touches the libadb-android library.
 * If a library update changes its API, this is the only place to fix.
 *
 * The key pair is generated once and saved in the app's private storage, so after
 * pairing once the phone remembers this app (until you clear app data or reinstall).
 */
class AdbManager private constructor(ctx: Context) : AbsAdbConnectionManager() {

    private val pk: PrivateKey
    private val cert: Certificate

    init {
        setApi(Build.VERSION.SDK_INT)
        val keyFile = File(ctx.filesDir, "adb_key.der")
        val certFile = File(ctx.filesDir, "adb_cert.der")
        var k: PrivateKey? = null
        var c: Certificate? = null
        if (keyFile.exists() && certFile.exists()) {
            try {
                k = KeyFactory.getInstance("RSA")
                    .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                c = CertificateFactory.getInstance("X.509")
                    .generateCertificate(ByteArrayInputStream(certFile.readBytes()))
            } catch (e: Exception) {
                k = null
                c = null
            }
        }
        if (k == null || c == null) {
            val pair = generate()
            k = pair.first
            c = pair.second
            keyFile.writeBytes(k.encoded)
            certFile.writeBytes(c.encoded)
        }
        pk = requireNotNull(k)
        cert = requireNotNull(c)
    }

    override fun getPrivateKey(): PrivateKey = pk

    override fun getCertificate(): Certificate = cert

    override fun getDeviceName(): String = "NetGate"

    private fun generate(): Pair<PrivateKey, Certificate> {
        val gen = KeyPairGenerator.getInstance("RSA")
        gen.initialize(2048, SecureRandom())
        val keyPair = gen.generateKeyPair()
        val publicKey = keyPair.public
        val privateKey = keyPair.private

        val subject = "CN=NetGate"
        val algorithm = "SHA512withRSA"
        val notBefore = Date()
        val notAfter = Date(System.currentTimeMillis() + 10L * 365L * 24L * 3600L * 1000L)

        val extensions = CertificateExtensions()
        extensions.set(
            "SubjectKeyIdentifier",
            SubjectKeyIdentifierExtension(KeyIdentifier(publicKey).identifier)
        )
        extensions.set("PrivateKeyUsage", PrivateKeyUsageExtension(notBefore, notAfter))

        val name = X500Name(subject)
        val info = X509CertInfo()
        info.set("version", CertificateVersion(2))
        info.set("serialNumber", CertificateSerialNumber(Random().nextInt() and Int.MAX_VALUE))
        info.set("algorithmID", CertificateAlgorithmId(AlgorithmId.get(algorithm)))
        info.set("subject", CertificateSubjectName(name))
        info.set("key", CertificateX509Key(publicKey))
        info.set("validity", CertificateValidity(notBefore, notAfter))
        info.set("issuer", CertificateIssuerName(name))
        info.set("extensions", extensions)

        val certificate = X509CertImpl(info)
        certificate.sign(privateKey, algorithm)
        return Pair(privateKey, certificate)
    }

    companion object {
        @Volatile
        private var inst: AdbManager? = null

        fun of(ctx: Context): AdbManager =
            inst ?: synchronized(this) {
                inst ?: AdbManager(ctx.applicationContext).also { inst = it }
            }
    }
}

/** Runs one shell command with shell (adb) permissions and returns its output. */
object Shell {
    fun run(ctx: Context, command: String): String {
        val stream = AdbManager.of(ctx).openStream("shell:$command")
        try {
            return stream.openInputStream().readBytes().toString(Charsets.UTF_8).trim()
        } catch (e: Exception) {
            AdbState.connected = false
            throw e
        } finally {
            try {
                stream.close()
            } catch (e: Exception) {
                // ignore
            }
        }
    }
}

/** Pair / connect helpers. All of these block, so call them off the main thread. */
object Adb {

    /** port == null -> discover the Wireless debugging port automatically. */
    fun connect(ctx: Context, port: Int?): String {
        val manager = try {
            AdbManager.of(ctx)
        } catch (e: Throwable) {
            return "ADB setup failed: ${e.message ?: e.javaClass.simpleName}"
        }
        try {
            if (port != null) manager.connect("127.0.0.1", port) else manager.autoConnect(ctx, 10_000L)
        } catch (e: Throwable) {
            AdbState.connected = false
            return "Connect failed: ${e.message ?: e.javaClass.simpleName}"
        }
        return verify(ctx)
    }

    fun pairAndConnect(ctx: Context, pairPort: Int, code: String): String {
        try {
            AdbManager.of(ctx).pair("127.0.0.1", pairPort, code)
        } catch (e: Throwable) {
            return "Pairing failed: ${e.message ?: e.javaClass.simpleName}"
        }
        AdbState.log("Paired. Connecting...")
        return connect(ctx, null)
    }

    private fun verify(ctx: Context): String {
        return try {
            val out = Shell.run(ctx, "echo netgate_ok")
            AdbState.connected = out.contains("netgate_ok")
            if (AdbState.connected) "Connected to ADB." else "Connected, but the shell did not answer."
        } catch (e: Throwable) {
            AdbState.connected = false
            "Shell test failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }
}
