package app.netgate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import kotlin.concurrent.thread

/**
 * Wireless-debugging pairing needs the "Pair with code" dialog open while you type the code,
 * and that dialog closes if you leave Settings. So the code is typed into a notification instead:
 * open Settings > Developer options > Wireless debugging > Pair device with pairing code,
 * pull down the notification, type "PORT CODE" (for example "37123 456789") and send.
 */
object PairHelper {
    private const val CHANNEL = "pairing"
    const val KEY = "pair_input"

    @Suppress("DEPRECATION")
    fun show(
        ctx: Context,
        status: String = "Open Wireless debugging > Pair device with pairing code, then type: PORT CODE"
    ) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "ADB pairing", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val remoteInput = RemoteInput.Builder(KEY)
            .setLabel("PORT CODE (e.g. 37123 456789)")
            .build()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getBroadcast(ctx, 2, Intent(ctx, PairReceiver::class.java), flags)
        val action = Notification.Action.Builder(
            Icon.createWithResource(ctx, android.R.drawable.ic_menu_send),
            "Enter pairing code",
            pi
        ).addRemoteInput(remoteInput).build()

        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(ctx, CHANNEL)
        } else {
            Notification.Builder(ctx)
        }
        val n = builder
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("NetGate ADB pairing")
            .setContentText(status)
            .setStyle(Notification.BigTextStyle().bigText(status))
            .addAction(action)
            .setOnlyAlertOnce(true)
            .build()
        nm.notify(42, n)
    }
}

class PairReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val text = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(PairHelper.KEY)?.toString() ?: return
        val parts = text.trim().split(Regex("\\s+"))
        val port = parts.getOrNull(0)?.toIntOrNull()
        val code = parts.getOrNull(1)
        val app = context.applicationContext
        if (port == null || code == null) {
            PairHelper.show(app, "Wrong format. Type the port, a space, then the code. Example: 37123 456789")
            return
        }
        val pending = goAsync()
        thread {
            val result = try {
                Adb.pairAndConnect(app, port, code)
            } catch (e: Throwable) {
                "Failed: ${e.message ?: e.javaClass.simpleName}"
            }
            AdbState.log(result)
            PairHelper.show(app, result)
            pending.finish()
        }
    }
}
