package dev.shizzi

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/** Shizzi+: the notifications for a reached data cap, an auto-blocked device and a block that failed. */
class HotspotAlerts(private val context: Context) {

    fun capReached(capBytes: Long, usedBytes: Long) = post(
        id = CAP_ID,
        title = context.getString(R.string.alert_cap_title),
        text = context.getString(
            R.string.alert_cap_text,
            Traffic.format(usedBytes),
            Traffic.format(capBytes),
        ),
    )

    fun deviceBlocked(name: String, mac: String, limitBytes: Long) = post(
        id = deviceId(mac),
        title = context.getString(R.string.alert_device_title, name),
        text = context.getString(R.string.alert_device_text, Traffic.format(limitBytes)),
    )

    fun blockFailed(name: String, mac: String, reason: String) = post(
        id = deviceId(mac),
        title = context.getString(R.string.alert_block_failed_title, name),
        text = context.getString(R.string.alert_block_failed_text, reason),
    )

    private fun post(id: Int, title: String, text: String) {
        createChannel()
        val open = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()

        runCatching { notificationManager().notify(id, notification) }
    }

    private fun deviceId(mac: String): Int = DEVICE_ID_BASE + (mac.hashCode() and 0xffff)

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.alert_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply { description = context.getString(R.string.alert_channel_description) }
        notificationManager().createNotificationChannel(channel)
    }

    private fun notificationManager(): NotificationManager =
        context.getSystemService(NotificationManager::class.java)

    private companion object {
        const val CHANNEL_ID = "hotspot-alerts"
        const val CAP_ID = 101
        const val DEVICE_ID_BASE = 1000
    }
}
