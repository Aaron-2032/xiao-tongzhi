package app.xiaotongzhi

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import com.google.android.gms.tasks.Tasks
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit

class ApiError(val code: Int, message: String) : Exception(message)

/** 唯一的資料來源：存檔、離線操作佇列、跟雲端同步。 */
object Store {
    private lateinit var ctx: Context
    private lateinit var file: AtomicFile
    private val flow = MutableStateFlow(State())
    val state: StateFlow<State> = flow
    private val syncLock = Any()

    fun init(c: Context) {
        ctx = c.applicationContext
        file = AtomicFile(File(ctx.filesDir, "state.json"))
        if (file.baseFile.exists()) {
            runCatching { flow.value = State.from(JSONObject(file.readFully().toString(Charsets.UTF_8))) }
        }
    }

    @Synchronized
    private fun update(f: (State) -> State) {
        val s = f(flow.value)
        if (s == flow.value) return
        val out = file.startWrite()
        try { out.write(s.json().toString().toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); throw e }
        flow.value = s
    }

    /** 先改手機上的資料（立刻有反應），再排隊送雲端；沒網路時連上會自動補送。 */
    fun op(op: JSONObject) {
        update { it.apply(op, System.currentTimeMillis()).copy(ops = it.ops + op) }
        if (op.getString("op").endsWith("Reminder")) Alarms.schedule(ctx)
        Notifier.clearHandled(ctx)
        SyncWorker.now(ctx)
    }
    fun op(name: String, id: String) = op(JSONObject().put("op", name).put("id", id))
    fun readAll() = op(JSONObject().put("op", "readAll").put("before", System.currentTimeMillis()))
    fun save(r: Reminder) = op(JSONObject().put("op", "saveReminder").put("reminder", r.json()))

    /** 把一則通知改成稍後再提醒。 */
    fun snooze(noticeId: String, title: String, body: String, minutes: Int) {
        val due = (System.currentTimeMillis() / 60_000 + minutes) * 60_000
        save(Reminder(UUID.randomUUID().toString(), title, body, due, Repeat.NONE))
        op("done", noticeId)
    }

    /** 記下「這則已經響過」。回傳 false 代表之前響過，不要再響。 */
    @Synchronized
    fun claim(n: Notice): Boolean {
        if (n.id in flow.value.shown) return false
        update { s ->
            s.copy(
                notices = if (s.notices.any { it.id == n.id }) s.notices else (listOf(n) + s.notices).sortedByDescending { it.createdAt },
                shown = (s.shown + n.id).takeLast(400),
            )
        }
        return true
    }

    /** 時間到的提醒：手機自己響，不需要網路。 */
    fun fireDue() {
        val now = System.currentTimeMillis()
        for (r in flow.value.reminders.filter { it.dueAt <= now + 500 }) {
            val n = Notice(r.noticeId, Category.REMINDER, r.title, r.body, "", r.dueAt)
            val fresh = claim(n)
            val next = r.repeat.next(r.dueAt, now)
            update { s ->
                val others = s.reminders.filter { it.id != r.id }
                s.copy(
                    reminders = (if (next != null) others + r.copy(dueAt = next) else others).sortedBy { it.dueAt },
                    ops = if (fresh) s.ops + JSONObject().put("op", "shown").put("id", r.noticeId) else s.ops,
                )
            }
            if (fresh) Notifier.show(ctx, n)
        }
    }

    // ---- 雲端 ----

    private fun post(path: String, body: JSONObject, token: String = flow.value.token): JSONObject {
        val c = URL(BuildConfig.SERVER + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.connectTimeout = 15_000; c.readTimeout = 20_000; c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            if (token.isNotEmpty()) c.setRequestProperty("Authorization", "Bearer $token")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (code >= 400) throw ApiError(code, runCatching { JSONObject(text).getString("error") }.getOrDefault("伺服器回應 $code"))
            return JSONObject(text)
        } finally { c.disconnect() }
    }

    private fun fcmToken(): String? = runCatching { Tasks.await(FirebaseMessaging.getInstance().token, 20, TimeUnit.SECONDS) }.getOrNull()

    fun pair(code: String) {
        val r = post("/v1/pair", JSONObject().put("code", code).put("name", "${Build.MANUFACTURER} ${Build.MODEL}").put("fcmToken", fcmToken()), "")
        update { State(token = r.getString("deviceToken"), pairedAt = System.currentTimeMillis()) }
        SyncWorker.periodic(ctx)
    }

    /** 送出離線操作、抓最新資料；漏掉的推播在這裡補響。 */
    fun sync() = synchronized(syncLock) {
        if (!flow.value.paired) return@synchronized
        val ops = flow.value.ops.take(100)
        val res = try {
            post("/v1/sync", JSONObject().put("ops", JSONArray(ops)).put("fcmToken", fcmToken()))
        } catch (e: ApiError) {
            if (e.code == 401) update { State() }   // 雲端已解除這支手機
            throw e
        }
        val now = System.currentTimeMillis()
        update { it.merge(res, ops.size, now) }
        flow.value.notices
            .filter { it.readAt == null && it.doneAt == null && now - it.createdAt < 24 * 3600_000 && it.createdAt > flow.value.pairedAt }
            .forEach { if (claim(it)) Notifier.show(ctx, it) }
        Notifier.clearHandled(ctx)
        Alarms.schedule(ctx)
    }

    fun sendTest() { post("/v1/test", JSONObject()) }

    fun unpair() {
        runCatching { post("/v1/unpair", JSONObject()) }
        update { State() }
        Alarms.schedule(ctx)
    }
}
