package app.xiaotongzhi.update

import android.app.ActivityManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.xiaotongzhi.BuildConfig
import app.xiaotongzhi.Notifier
import app.xiaotongzhi.R
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class UpdateInfo(val versionCode: Int, val versionName: String, val apkUrl: String, val sha256: String, val changelog: String) {
    val isNewer get() = versionCode > BuildConfig.VERSION_CODE
}

/** 從自己的 GitHub Release 更新（做法沿用小工具箱）。只接受同一把簽章、版本較新的檔案。 */
object Updater {
    private const val RELEASES = "https://github.com/${BuildConfig.REPO}/releases"
    private val HOSTS = setOf("github.com", "objects.githubusercontent.com", "release-assets.githubusercontent.com")
    private const val MAX = 60L * 1024 * 1024

    private fun open(start: String): HttpURLConnection {
        var u = URL(start)
        repeat(6) {
            if (u.protocol != "https" || u.host.lowercase() !in HOSTS) throw Exception("拒絕不明來源：${u.host}")
            val c = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = false
                setRequestProperty("Cache-Control", "no-cache")
            }
            val code = c.responseCode
            if (code == 200) return c
            val next = c.getHeaderField("Location")
            c.disconnect()
            if (code !in 300..399 || next == null) throw Exception(if (code == 404) "還沒有發佈任何版本" else "GitHub 回應 $code")
            u = URL(u, next)
        }
        throw Exception("轉址次數過多")
    }

    fun latest(): UpdateInfo {
        val j = JSONObject(open("$RELEASES/latest/download/version.json").inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
        val info = UpdateInfo(j.getInt("versionCode"), j.getString("versionName"), j.getString("apkUrl"), j.getString("sha256"), j.optString("changelog"))
        if (!info.apkUrl.startsWith("$RELEASES/download/")) throw Exception("更新檔位址不正確")
        return info
    }

    fun download(c: Context, info: UpdateInfo, progress: (Int) -> Unit = {}): File {
        val dir = File(c.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val out = File(dir, "update.apk")
        val conn = open(info.apkUrl)
        val total = conn.contentLengthLong
        val md = MessageDigest.getInstance("SHA-256")
        conn.inputStream.use { input ->
            out.outputStream().use { os ->
                val buf = ByteArray(64 * 1024); var done = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    done += n
                    if (done > MAX) throw Exception("更新檔過大")
                    os.write(buf, 0, n); md.update(buf, 0, n)
                    if (total > 0) progress((done * 100 / total).toInt())
                }
            }
        }
        if (!md.digest().joinToString("") { "%02x".format(it) }.equals(info.sha256, true)) throw Exception("下載不完整，請再試一次")
        verify(c, out)
        return out
    }

    private fun signers(p: PackageInfo?): Set<String>? =
        if (Build.VERSION.SDK_INT >= 28) p?.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()
        else @Suppress("DEPRECATION") p?.signatures?.map { it.toCharsString() }?.toSet()

    @Suppress("DEPRECATION")
    private fun verify(c: Context, apk: File) {
        val pm = c.packageManager
        val flag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val a = pm.getPackageArchiveInfo(apk.path, flag) ?: throw Exception("更新檔格式錯誤")
        if (a.packageName != c.packageName) throw Exception("更新檔不是小通知")
        if (PackageInfoCompat.getLongVersionCode(a) <= BuildConfig.VERSION_CODE) throw Exception("更新檔沒有比較新")
        val mine = signers(pm.getPackageInfo(c.packageName, flag))
        if (mine.isNullOrEmpty() || mine != signers(a)) throw Exception("更新檔簽章不符，已拒絕安裝")
    }

    /** Android 12 以上會嘗試直接更新；系統若要求確認，會轉到 InstallResultReceiver。 */
    fun install(c: Context, apk: File) {
        val pi = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("base.apk", 0, apk.length()).use { os -> apk.inputStream().use { it.copyTo(os) }; s.fsync(os) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            s.commit(PendingIntent.getBroadcast(c, id, Intent(c, InstallResultReceiver::class.java), flags).intentSender)
        }
    }

    val inForeground: Boolean get() {
        val p = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(p)
        return p.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    fun tell(c: Context, title: String, text: String, tap: Intent?) {
        val b = NotificationCompat.Builder(c, Notifier.UPDATE_CHANNEL).setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title).setContentText(text).setAutoCancel(true)
        if (tap != null) b.setContentIntent(PendingIntent.getActivity(c, 1, tap, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        try { NotificationManagerCompat.from(c).notify(2, b.build()) } catch (_: SecurityException) {}
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (val st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(i, Intent.EXTRA_INTENT, Intent::class.java)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return
                if (Updater.inForeground) c.startActivity(confirm)
                else Updater.tell(c, "小通知有新版本", "點這裡安裝", confirm)
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
            else -> Updater.tell(c, "更新沒有成功", i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "代碼 $st", null)
        }
    }
}

/** 每 6 小時看一次有沒有新版，有就在背景裝好。 */
class UpdateWorker(c: Context, p: WorkerParameters) : Worker(c, p) {
    override fun doWork(): Result {
        try {
            if (Updater.inForeground) return Result.success()   // 正在用 App 時不打斷
            val info = Updater.latest()
            if (info.isNewer) Updater.install(applicationContext, Updater.download(applicationContext, info))
        } catch (_: Exception) {}   // 下一輪再試
        return Result.success()
    }

    companion object {
        fun periodic(c: Context) {
            WorkManager.getInstance(c).enqueueUniquePeriodicWork(
                "update", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<UpdateWorker>(6, TimeUnit.HOURS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(),
            )
        }
    }
}
