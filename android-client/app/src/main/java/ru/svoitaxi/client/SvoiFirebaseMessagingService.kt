package ru.svoitaxi.client

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class SvoiFirebaseMessagingService : FirebaseMessagingService() {
    companion object {
        // A new channel ID is intentional. Android persists channel sound settings
        // across app updates, so reusing the old channel could leave clients silent.
        private const val CHANNEL_ID = "svoi_client_orders_v2"
        private const val CHANNEL_NAME = "Заказы Свои Такси"
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        FcmTokenStore.save(this, token)
        AppVisibility.activity()?.runOnUiThread {
            AppVisibility.activity()?.dispatchFcmToken(token)
        }
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        val kind = remoteMessage.data["kind"]?.trim().orEmpty()
        if (kind != "client-assigned" && kind != "client-arrived") return

        val orderId = remoteMessage.data["orderId"]?.trim().orEmpty()
        if (orderId.isEmpty()) return
        val orderUrl = OrderDeepLink.normalize(remoteMessage.data["url"]) ?: return
        val arrived = kind == "client-arrived"
        val title = remoteMessage.data["title"]?.trim().takeUnless { it.isNullOrEmpty() }
            ?: if (arrived) "🚕 Машина на месте" else "🚕 Машина назначена"
        val body = remoteMessage.data["body"]?.trim().takeUnless { it.isNullOrEmpty() }
            ?: if (arrived) "Машина на месте, вас ожидает" else "Водитель принял ваш заказ"

        if (arrived) {
            val activity = AppVisibility.activity()
            if (activity != null && activity.isShowingOrder(orderId)) {
                activity.runOnUiThread { activity.dispatchClientArrived(orderId) }
            }
        }

        // Always post the native notification, including while the app is open.
        // This gives the client the same audible signal in foreground/background
        // without relying on WebView autoplay permissions.
        showOrderNotification(orderId, orderUrl, title, body)
    }

    private fun showOrderNotification(orderId: String, orderUrl: String, title: String, body: String) {
        val manager = getSystemService(NotificationManager::class.java)
        val notificationSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Звуковые уведомления о статусе заказа"
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 260L, 120L, 260L)
                setSound(notificationSound, null)
            }
        )

        val openOrder = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_ORDER_URL, orderUrl)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            orderId.hashCode(),
            openOrder,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.svoi_notification_icon)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        if (android.os.Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            manager.notify(orderId.hashCode(), notification)
        }
    }
}
