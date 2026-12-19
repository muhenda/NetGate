package app.netgate

import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.ParcelFileDescriptor
import java.io.FileInputStream

/**
 * A local-only "black hole" VPN.
 *
 * Only the apps you blocked are routed into this VPN (addAllowedApplication).
 * Every packet they send is read and thrown away, so they have no internet.
 * All other apps bypass the VPN completely. No data ever leaves the phone.
 */
class BlockVpnService : VpnService() {

    companion object {
        @Volatile
        var instance: BlockVpnService? = null
    }

    @Volatile
    private var tun: ParcelFileDescriptor? = null
    private var callback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var onWifi = false

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        registerNetwork()
        rebuild()
        return START_STICKY
    }

    override fun onDestroy() {
        closeTun()
        unregisterNetwork()
        instance = null
        super.onDestroy()
    }

    override fun onRevoke() {
        // The user turned the VPN off from system settings, or another VPN took over.
        shutdown()
    }

    fun shutdown() {
        closeTun()
        unregisterNetwork()
        stopSelf()
    }

    // ---- building the tunnel -------------------------------------------

    @Synchronized
    private fun rebuild() {
        closeTun()
        val prefs = Prefs(this)
        val blocked = Engine.activeBlocked(prefs)
        if (blocked.isEmpty()) {
            shutdown()
            return
        }
        // "Mobile data only": on Wi-Fi keep the service alive but let everything through.
        if (prefs.mobileOnly && onWifi) return

        val builder = Builder()
            .setSession("NetGate")
            .addAddress("10.255.0.2", 32)
            .addRoute("0.0.0.0", 0)
            .addAddress("fd00:1:fd00::2", 128)
            .addRoute("::", 0)
            .setBlocking(true)

        var added = 0
        for (pkg in blocked) {
            try {
                builder.addAllowedApplication(pkg)
                added++
            } catch (e: PackageManager.NameNotFoundException) {
                // app was uninstalled; ignore
            }
        }
        // With no allowed apps Android would route EVERYTHING into the VPN, so never do that.
        if (added == 0) return

        val fd: ParcelFileDescriptor? = try {
            builder.establish()
        } catch (e: Exception) {
            AdbState.log("VPN establish failed: ${e.message}")
            null
        }
        if (fd == null) return
        tun = fd

        Thread {
            val input = FileInputStream(fd.fileDescriptor)
            val buf = ByteArray(32767)
            try {
                while (tun === fd) {
                    if (input.read(buf) < 0) break // read and discard
                }
            } catch (e: Exception) {
                // tunnel closed
            }
        }.start()
    }

    @Synchronized
    private fun closeTun() {
        val fd = tun
        tun = null
        try {
            fd?.close()
        } catch (e: Exception) {
            // ignore
        }
    }

    // ---- watch Wi-Fi / mobile changes ----------------------------------

    private fun registerNetwork() {
        if (callback != null) return
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                if (wifi != onWifi) {
                    onWifi = wifi
                    rebuild()
                }
            }

            override fun onLost(network: Network) {
                if (onWifi) {
                    onWifi = false
                    rebuild()
                }
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
            callback = cb
        } catch (e: Exception) {
            AdbState.log("Network watch failed: ${e.message}")
        }
    }

    private fun unregisterNetwork() {
        val cb = callback ?: return
        callback = null
        try {
            getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb)
        } catch (e: Exception) {
            // ignore
        }
    }
}
