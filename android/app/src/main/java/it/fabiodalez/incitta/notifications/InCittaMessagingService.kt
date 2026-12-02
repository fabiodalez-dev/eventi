package it.fabiodalez.incitta.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import it.fabiodalez.incitta.MainActivity
import it.fabiodalez.incitta.R
import it.fabiodalez.incitta.data.LocalStore
import it.fabiodalez.incitta.data.management.ManagementNoticeTarget
import it.fabiodalez.incitta.data.management.noticeTarget

class InCittaMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) { PushRegistration.register(applicationContext, token) }

    override fun onMessageReceived(message: RemoteMessage) {
        val session = LocalStore(this).readSession() ?: return
        if (!PushRegistration.enabled(this) || message.data["user_id"] != session.user.id.toString()) return
        it.fabiodalez.incitta.data.CommunityUpdates.changed()
        /* Una notifica dell'app dice che sul server qualcosa è cambiato: se l'app è aperta rilegge profilo e salvati senza aspettare il prossimo giro. */
        if (it.fabiodalez.incitta.data.pushConcernsSession(message.data)) it.fabiodalez.incitta.data.SessionSync.pushArrived()
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("eventi", getString(R.string.notification_channel), NotificationManager.IMPORTANCE_DEFAULT).apply { setShowBadge(true) })
        val target = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            /* Un avviso a chi gestisce apre la schermata della gestione (P12); gli altri il loro `url`. */
            data = Uri.parse(noticeTarget(ManagementNoticeTarget.fromPush(message.data), message.data["url"] ?: ""))
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }.let { NotificationLinkProof.stamp(this, it, session.user.id) }
        val id = (message.data["notification_id"] ?: message.messageId ?: message.data.toString()).hashCode()
        val pending = PendingIntent.getActivity(this, id, target, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, "eventi")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(message.data["title"] ?: getString(R.string.app_name))
            .setContentText(message.data["body"].orEmpty())
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.data["body"].orEmpty()))
            .setContentIntent(pending).setAutoCancel(true)
            .setNumber(1).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        try { manager.notify(id, notification) } catch (_: SecurityException) { }
    }
}
