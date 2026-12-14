package app.xiaotongzhi

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

/** 提醒一律以台灣時間計算，跟雲端同一套規則。 */
val TAIPEI: ZoneId = ZoneOffset.ofHours(8)

enum class Category(val key: String, val label: String) {
    MINGGUANG("mingguang", "明光"), REMINDER("reminder", "提醒"), DONE("done", "做完"), GENERAL("general", "一般");

    companion object { fun of(key: String) = entries.find { it.key == key } ?: GENERAL }
}

enum class Repeat(val key: String, val label: String) {
    NONE("none", "不重複"), DAILY("daily", "每天"), WEEKDAYS("weekdays", "平日"), WEEKLY("weekly", "每週"), MONTHLY("monthly", "每月");

    /** 下一次時間（一定晚於 now）；不重複則 null。規則須與 worker/src/time.js 的 nextDue 相同。 */
    fun next(due: Long, now: Long): Long? {
        val base = LocalDateTime.ofInstant(Instant.ofEpochMilli(due), TAIPEI)
        fun ms(t: LocalDateTime) = t.atZone(TAIPEI).toInstant().toEpochMilli()
        if (this == NONE) return null
        if (this == MONTHLY) {
            var i = 1L
            while (true) {
                val ym = YearMonth.from(base).plusMonths(i++)
                val t = ms(ym.atDay(minOf(base.dayOfMonth, ym.lengthOfMonth())).atTime(base.hour, base.minute))
                if (t > now) return t
            }
        }
        val step = if (this == WEEKLY) 7L else 1L
        var t = base.plusDays(step)
        while (ms(t) <= now) t = t.plusDays(step)
        if (this == WEEKDAYS) while (t.dayOfWeek == DayOfWeek.SATURDAY || t.dayOfWeek == DayOfWeek.SUNDAY) t = t.plusDays(1)
        return ms(t)
    }

    companion object { fun of(key: String) = entries.find { it.key == key } ?: NONE }
}

data class Notice(
    val id: String, val category: Category, val title: String, val body: String, val link: String,
    val createdAt: Long, val readAt: Long? = null, val doneAt: Long? = null,
) {
    /** 「複製」按鈕放進剪貼簿的文字：時間｜標題，下一行是內容。 */
    val copyText: String get() {
        val t = LocalDateTime.ofInstant(Instant.ofEpochMilli(createdAt), TAIPEI)
        val at = "%d-%02d-%02d %02d:%02d".format(java.util.Locale.ROOT, t.year, t.monthValue, t.dayOfMonth, t.hour, t.minute)
        return listOf("$at｜$title", body).filter { it.isNotBlank() }.joinToString("\n")
    }

    fun json(): JSONObject = JSONObject().put("id", id).put("category", category.key).put("title", title).put("body", body)
        .put("link", link).put("createdAt", createdAt).put("readAt", readAt).put("doneAt", doneAt)

    companion object {
        fun from(j: JSONObject) = Notice(
            j.getString("id"), Category.of(j.optString("category")), j.getString("title"), j.text("body"), j.text("link"),
            j.getLong("createdAt"), j.time("readAt"), j.time("doneAt"),
        )
    }
}

data class Reminder(val id: String, val title: String, val body: String, val dueAt: Long, val repeat: Repeat) {
    val noticeId get() = "r_${id}_$dueAt"
    fun json(): JSONObject = JSONObject().put("id", id).put("title", title).put("body", body).put("dueAt", dueAt).put("repeat", repeat.key)

    companion object {
        fun from(j: JSONObject) = Reminder(j.getString("id"), j.getString("title"), j.text("body"), j.getLong("dueAt"), Repeat.of(j.optString("repeat")))
    }
}

/** 手機上的全部資料。ops＝還沒送到雲端的操作，shown＝已經跳過通知的編號（避免重複響）。 */
data class State(
    val notices: List<Notice> = emptyList(),
    val reminders: List<Reminder> = emptyList(),
    val ops: List<JSONObject> = emptyList(),
    val shown: List<String> = emptyList(),
    val token: String = "",
    val pairedAt: Long = 0,
) {
    val paired get() = token.isNotEmpty()
    val unread get() = notices.count { it.readAt == null && it.doneAt == null }

    fun json(): JSONObject = JSONObject()
        .put("notices", JSONArray(notices.map { it.json() })).put("reminders", JSONArray(reminders.map { it.json() }))
        .put("ops", JSONArray(ops)).put("shown", JSONArray(shown)).put("token", token).put("pairedAt", pairedAt)

    /** 把一個操作套到手機上的資料；雲端的 applyOp 做同樣的事。 */
    fun apply(op: JSONObject, now: Long): State {
        val id = op.optString("id")
        fun edit(f: (Notice) -> Notice) = copy(notices = notices.map { if (it.id == id) f(it) else it })
        return when (op.getString("op")) {
            "saveReminder" -> Reminder.from(op.getJSONObject("reminder")).let { r ->
                copy(reminders = (reminders.filter { it.id != r.id } + r).sortedBy { it.dueAt })
            }
            "cancelReminder" -> copy(reminders = reminders.filter { it.id != id })
            "readAll" -> copy(notices = notices.map { if (it.readAt == null && it.createdAt <= op.getLong("before")) it.copy(readAt = now) else it })
            "read" -> edit { it.copy(readAt = it.readAt ?: now) }
            "done" -> edit { it.copy(readAt = it.readAt ?: now, doneAt = it.doneAt ?: now) }
            "undone" -> edit { it.copy(doneAt = null) }
            "deleteNotice" -> copy(notices = notices.filter { it.id != id })
            else -> this
        }
    }

    /**
     * 用雲端資料更新手機：sent 筆操作已送達；連線期間新增的操作重新套用，才不會被蓋掉。
     * 剛在手機響、雲端還沒寫進去的紀錄先留著。
     */
    fun merge(server: JSONObject, sent: Int, now: Long): State {
        val rest = ops.drop(sent)
        val remote = server.getJSONArray("notices").objects().map(Notice::from)
        val ids = remote.map { it.id }.toSet()
        val fresh = notices.filter { it.id !in ids && it.id in shown && now - it.createdAt < 5 * 60_000 }
        val base = copy(
            notices = (remote + fresh).sortedByDescending { it.createdAt },
            reminders = server.getJSONArray("reminders").objects().map(Reminder::from).filter { it.noticeId !in shown },
            ops = rest,
        )
        return rest.fold(base) { s, op -> s.apply(op, now) }
    }

    companion object {
        fun from(j: JSONObject) = State(
            j.getJSONArray("notices").objects().map(Notice::from), j.getJSONArray("reminders").objects().map(Reminder::from),
            j.getJSONArray("ops").objects(), j.getJSONArray("shown").let { a -> List(a.length()) { a.getString(it) } },
            j.getString("token"), j.optLong("pairedAt"),
        )
    }
}

fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }
private fun JSONObject.text(k: String) = if (isNull(k)) "" else optString(k)
private fun JSONObject.time(k: String) = if (isNull(k)) null else optLong(k)
