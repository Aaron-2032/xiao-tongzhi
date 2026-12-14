package app.xiaotongzhi

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.xiaotongzhi.update.UpdateWorker
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.util.concurrent.TimeUnit

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Notifier.createChannels(this)
        if (Store.state.value.paired) SyncWorker.periodic(this)
        UpdateWorker.periodic(this)
    }
}

/** 雲端推播進來的地方；App 沒開也會被系統叫起來。 */
class PushService : FirebaseMessagingService() {
    override fun onMessageReceived(m: RemoteMessage) {
        val d = m.data
        if (!Store.state.value.paired) return
        if (d["type"] == "notice") {
            val n = Notice(
                d["id"] ?: return, Category.of(d["category"].orEmpty()), d["title"] ?: return, d["body"].orEmpty(), d["link"].orEmpty(),
                d["createdAt"]?.toLongOrNull() ?: System.currentTimeMillis(),
            )
            if (Store.claim(n)) Notifier.show(this, n)
        }
        SyncWorker.now(this)
    }

    override fun onNewToken(token: String) { if (Store.state.value.paired) SyncWorker.now(this) }
}

/** 只排「最近的一則」，響完再排下一則。 */
object Alarms {
    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(c, 0, Intent(c, AlarmReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val next = Store.state.value.reminders.minOfOrNull { it.dueAt }
        if (next == null) { am.cancel(pi); return }
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        } catch (_: SecurityException) {   // Android 12 使用者關掉鬧鐘權限時的退路，雲端推播仍會準時
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Store.fireDue()
        Alarms.schedule(c)
        SyncWorker.now(c)
    }
}

/** 開機、更新 App、改時間之後重新排鬧鐘。 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Store.fireDue()
        Alarms.schedule(c)
        if (Store.state.value.paired) SyncWorker.now(c)
    }
}

/** 通知上的按鈕。 */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getStringExtra("id") ?: return
        when (i.action) {
            "copy" -> { Notifier.copy(c, i.getStringExtra("text").orEmpty()); return }   // 複製完通知留著
            "done" -> Store.op("done", id)
            "snooze" -> Store.snooze(id, i.getStringExtra("title").orEmpty(), i.getStringExtra("body").orEmpty(), i.getIntExtra("minutes", 60))
        }
        NotificationManagerCompat.from(c).cancel(id, 0)
    }
}

class SyncWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result = try {
        Store.sync(); Result.success()
    } catch (e: ApiError) {
        if (e.code in 400..499) Result.failure() else Result.retry()
    } catch (_: Exception) { Result.retry() }

    companion object {
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun now(c: Context) {
            WorkManager.getInstance(c).enqueueUniqueWork(
                "sync", ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(online).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS).build(),
            )
        }

        /** 保險：萬一推播被系統擋掉，最慢約 15 分鐘後補上。 */
        fun periodic(c: Context) {
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(
                "sync-periodic", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(online).build(),
            )
        }
    }
}
