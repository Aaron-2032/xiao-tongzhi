package app.xiaotongzhi

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** 重複規則的答案跟 worker/test 的「時間計算」一致，兩邊才不會各算各的。 */
class ModelTest {
    private fun t(s: String) = LocalDateTime.parse(s).atZone(TAIPEI).toInstant().toEpochMilli()
    private fun op(name: String, id: String) = JSONObject().put("op", name).put("id", id)
    private fun server(vararg n: Notice, r: List<Reminder> = emptyList()) =
        JSONObject().put("notices", JSONArray(n.map { it.json() })).put("reminders", JSONArray(r.map { it.json() }))
    private fun notice(id: String, at: Long = 1000) = Notice(id, Category.DONE, "標題", "", "", at)

    @Test fun 重複時間() {
        val d = t("2026-12-18T20:00")
        assertNull(Repeat.NONE.next(d, d))
        assertEquals(t("2026-12-21T20:00"), Repeat.WEEKDAYS.next(d, d))
        assertEquals(t("2027-01-01T20:00"), Repeat.WEEKLY.next(d, d + 8 * 86400_000L))
        assertEquals(t("2027-02-28T09:00"), Repeat.MONTHLY.next(t("2027-01-31T09:00"), t("2027-01-31T09:00")))
        assertEquals(t("2026-12-21T20:00"), Repeat.DAILY.next(d, t("2026-12-20T21:00")))
    }

    @Test fun 複製的文字有時間標題和內容() {
        val n = Notice("a", Category.MINGGUANG, "打單塞車", "目前排隊 8 封。", "", t("2026-12-14T09:05"))
        assertEquals("2026-12-14 09:05｜打單塞車\n目前排隊 8 封。", n.copyText)
        assertEquals("2026-12-14 09:05｜打單塞車", n.copy(body = "").copyText)
    }

    @Test fun 存檔讀回一樣() {
        val s = State(listOf(notice("a").copy(readAt = 5)), listOf(Reminder("r", "事", "", 9, Repeat.DAILY)), listOf(op("done", "a")), listOf("a"), "tok", 3)
        val b = State.from(JSONObject(s.json().toString()))
        assertEquals(s.copy(ops = emptyList()), b.copy(ops = emptyList()))
        assertEquals("done", b.ops.single().getString("op"))
        assertNull(b.notices[0].doneAt)
    }

    @Test fun 同步期間新增的操作不會被蓋掉() {
        val s = State(listOf(notice("a"), notice("b")), ops = listOf(op("read", "a"), op("done", "b")))
        val m = s.merge(server(notice("a").copy(readAt = 7), notice("b")), sent = 1, now = 2000)
        assertEquals(1, m.ops.size)
        assertNotNull(m.notices.first { it.id == "b" }.doneAt)
    }

    @Test fun 手機剛響過的提醒不會被舊資料叫回來() {
        val now = 10_000_000L
        val r = Reminder("rem", "事", "", now - 1000, Repeat.NONE)
        val fired = notice(r.noticeId, r.dueAt)
        val m = State(listOf(fired), shown = listOf(r.noticeId)).merge(server(r = listOf(r)), 0, now)
        assertTrue(m.reminders.isEmpty())
        assertEquals(1, m.notices.size)
    }
}
