package app.xiaotongzhi

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** 每一類各自一個系統頻道，鈴聲、震動都在系統設定裡改。 */
object Notifier {
    const val UPDATE_CHANNEL = "update"

    private fun sound(c: Context, cat: Category): Uri = when (cat) {
        Category.MINGGUANG -> raw(c, "chime_mingguang")
        Category.REMINDER -> raw(c, "chime_reminder")
        Category.DONE -> raw(c, "chime_done")
        Category.GENERAL -> Settings.System.DEFAULT_NOTIFICATION_URI
    }
    private fun raw(c: Context, name: String) = Uri.parse("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${c.packageName}/raw/$name")

    fun createChannels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        val about = mapOf(
            Category.MINGGUANG to "明光那邊有新動作", Category.REMINDER to "到時間的提醒",
            Category.DONE to "Claude 做完事情", Category.GENERAL to "其他通知",
        )
        nm.createNotificationChannels(Category.entries.map {
            NotificationChannel(it.key, it.label, NotificationManager.IMPORTANCE_HIGH).apply {
                description = about[it]; setSound(sound(c, it), attrs); enableVibration(true)
            }
        } + NotificationChannel(UPDATE_CHANNEL, "App 更新", NotificationManager.IMPORTANCE_LOW))
    }

    /** 目前鈴聲的名稱，給設定頁顯示。 */
    fun soundName(c: Context, cat: Category): String {
        val ch = c.getSystemService(NotificationManager::class.java).getNotificationChannel(cat.key) ?: return ""
        if (ch.importance == NotificationManager.IMPORTANCE_NONE) return "已關閉"
        val s = ch.sound
        return when {
            s == null || ch.importance < NotificationManager.IMPORTANCE_DEFAULT -> "靜音"
            s.toString().startsWith("android.resource://${c.packageName}") -> "小通知內建"
            s == Settings.System.DEFAULT_NOTIFICATION_URI -> "手機預設"
            else -> runCatching { RingtoneManager.getRingtone(c, s)?.getTitle(c) }.getOrNull() ?: "自訂"
        }
    }

    /** 已讀、已完成或刪除的，通知欄也一起收掉。 */
    fun clearHandled(c: Context) {
        val open = Store.state.value.notices.filter { it.readAt == null && it.doneAt == null }.map { it.id }.toSet()
        val nm = NotificationManagerCompat.from(c)
        nm.activeNotifications.forEach { n -> n.tag?.let { if (it !in open && Category.entries.any { k -> k.key == NotificationCompat.getChannelId(n.notification) }) nm.cancel(it, n.id) } }
    }

    fun copy(c: Context, text: String) {
        c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("小通知", text))
        Toast.makeText(c, "已複製", Toast.LENGTH_SHORT).show()
    }

    fun canNotify(c: Context) = NotificationManagerCompat.from(c).areNotificationsEnabled()

    private fun action(c: Context, n: Notice, name: String, minutes: Int = 0) = PendingIntent.getBroadcast(
        c, "$name$minutes".hashCode(),
        Intent(c, ActionReceiver::class.java).setAction(name).setData(Uri.parse("notice:${Uri.encode(n.id)}"))
            .putExtra("id", n.id).putExtra("title", n.title).putExtra("body", n.body).putExtra("minutes", minutes).putExtra("text", n.copyText),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun show(c: Context, n: Notice) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(
            c, 0, Intent(c, MainActivity::class.java).setAction("open").setData(Uri.parse("notice:${Uri.encode(n.id)}")).putExtra("notice", n.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val b = NotificationCompat.Builder(c, n.category.key)
            .setSmallIcon(R.drawable.ic_bell).setColor(0xFF0088FF.toInt())
            .setContentTitle(n.title).setWhen(n.createdAt).setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(if (n.category == Category.REMINDER) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_EVENT)
            .setContentIntent(open).setAutoCancel(true)
        if (n.body.isNotBlank()) b.setContentText(n.body).setStyle(NotificationCompat.BigTextStyle().bigText(n.body))
        if (n.category == Category.REMINDER) {
            b.addAction(0, "完成", action(c, n, "done"))
            b.addAction(0, "10 分鐘後", action(c, n, "snooze", 10))
        } else b.addAction(0, "複製", action(c, n, "copy"))   // 系統最多顯示 3 顆按鈕，提醒已經滿了，要複製從內容頁
        b.addAction(0, "1 小時後", action(c, n, "snooze", 60))
        NotificationManagerCompat.from(c).notify(n.id, 0, b.build())
    }
}
