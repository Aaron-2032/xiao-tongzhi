package app.xiaotongzhi.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.xiaotongzhi.BuildConfig
import app.xiaotongzhi.Category
import app.xiaotongzhi.Notice
import app.xiaotongzhi.Notifier
import app.xiaotongzhi.R
import app.xiaotongzhi.Reminder
import app.xiaotongzhi.Repeat
import app.xiaotongzhi.State
import app.xiaotongzhi.Store
import app.xiaotongzhi.TAIPEI
import app.xiaotongzhi.update.UpdateInfo
import app.xiaotongzhi.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.UUID

// ---- 時間文字 ----

private fun local(ms: Long) = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), TAIPEI)
private fun today() = LocalDate.now(TAIPEI)
private fun week(d: LocalDate) = "週" + "一二三四五六日"[d.dayOfWeek.value - 1]
private fun clock(ms: Long) = local(ms).let { "%d:%02d".format(it.hour, it.minute) }
private fun day(d: LocalDate): String = when (ChronoUnit.DAYS.between(today(), d)) {
    0L -> "今天"; 1L -> "明天"; -1L -> "昨天"
    else -> (if (d.year == today().year) "" else "${d.year} 年 ") + "${d.monthValue} 月 ${d.dayOfMonth} 日 ${week(d)}"
}

@Composable
private fun listPadding(): PaddingValues {
    val bars = WindowInsets.systemBars.asPaddingValues()
    return PaddingValues(top = bars.calculateTopPadding() + 12.dp, bottom = bars.calculateBottomPadding() + 96.dp)
}

// ---- 主畫面 ----

@Composable
fun Root(open: String?, onOpened: () -> Unit, settings: Boolean, onSettings: () -> Unit) {
    val s by Store.state.collectAsState()
    if (!s.paired) { PairScreen(); return }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<Reminder?>(null) }
    LaunchedEffect(open) { if (open != null) { tab = 0; detail = open; onOpened() } }
    LaunchedEffect(settings) { if (settings) { tab = 2; onSettings() } }

    AskNotification()
    GlassTabs(
        listOf(Tab("通知", R.drawable.ic_bell, s.unread), Tab("提醒", R.drawable.ic_clock), Tab("設定", R.drawable.ic_gear)),
        tab, { tab = it }, Modifier.navigationBarsPadding(),
    ) {
        when (tab) {
            0 -> NoticeList(s) { detail = it.id; if (it.readAt == null) Store.op("read", it.id) }
            1 -> ReminderList(s, { edit = draft() }, { edit = it })
            else -> SettingsScreen()
        }
    }
    s.notices.find { it.id == detail }?.let { NoticeSheet(it) { detail = null } }
    edit?.let { r -> ReminderSheet(r, isNew = s.reminders.none { it.id == r.id }) { edit = null } }
}

/** 配對好才問通知權限，這時候使用者知道為什麼要開。 */
@Composable
private fun AskNotification() {
    val c = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33 && !Notifier.canNotify(c)) ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
}

// ---- 配對 ----

@Composable
private fun PairScreen() {
    var code by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize().background(P.bg)) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(64.dp))
            Box(Modifier.size(96.dp).clip(RoundedCornerShape(22.dp)).background(Brush.verticalGradient(listOf(Color(0xFF3DA9FF), Color(0xFF0070F0)))), Alignment.Center) {
                Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(144.dp))
            }
            Spacer(Modifier.height(4.dp))
            T("小通知", Type.largeTitle)
            T("輸入 8 位數配對碼，這支手機就能收到你的通知。配對碼請向 Claude 索取。", Type.body, P.label2, align = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(P.card).padding(vertical = 18.dp, horizontal = 16.dp)) {
                Field(
                    code, "配對碼", style = Type.title2.copy(textAlign = TextAlign.Center, letterSpacing = 4.sp), single = true,
                    options = KeyboardOptions(keyboardType = KeyboardType.Number),
                ) { code = it.filter(Char::isDigit).take(8); error = "" }
            }
            if (error.isNotEmpty()) T(error, Type.sub, P.red, align = TextAlign.Center)
            BigButton(if (busy) "配對中…" else "配對", enabled = code.length == 8 && !busy) {
                busy = true
                scope.launch {
                    try { withContext(Dispatchers.IO) { Store.pair(code); runCatching { Store.sync() } } }
                    catch (e: Exception) { error = friendly(e) }
                    busy = false
                }
            }
        }
    }
}

private fun friendly(e: Exception) = when (e) {
    is app.xiaotongzhi.ApiError -> e.message ?: "伺服器錯誤"
    is java.io.IOException -> "連不上網路，請檢查連線後再試"
    else -> e.message ?: "發生錯誤"
}

// ---- 通知紀錄 ----

@Composable
private fun NoticeList(s: State, onOpen: (Notice) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), listPadding()) {
        item { LargeTitle("通知") { if (s.unread > 0) TextButton("全部已讀") { Store.readAll() } } }
        if (s.notices.isEmpty()) item {
            Empty(R.drawable.ic_bell, "還沒有通知", "跟 Claude 說「做完用小通知通知我」，或請系統在有新動作時通知你。")
        }
        s.notices.groupBy { local(it.createdAt).toLocalDate() }.forEach { (d, list) -> group(day(d), list, { it.id }) { n -> NoticeRow(n) { onOpen(n) } } }
    }
}

private fun <T : Any> LazyListScope.group(title: String, list: List<T>, key: (T) -> Any, row: @Composable (T) -> Unit) {
    item(key = "h-$title") { SectionHeader(title) }
    itemsIndexed(list, key = { _, it -> key(it) }) { i, it ->
        Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(groupShape(i, list.size)).background(P.card)) {
            if (i > 0) Line(66.dp)
            row(it)
        }
    }
}

@Composable
private fun NoticeRow(n: Notice, onClick: () -> Unit) {
    val unread = n.readAt == null && n.doneAt == null
    Row(
        Modifier.fillMaxWidth().tap("查看內容", onClick = onClick).heightIn(min = 60.dp).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)
            .semantics(mergeDescendants = true) { if (unread) contentDescription = "未讀" },
    ) {
        Badge(n.category.icon, n.category.color)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                T(n.title, if (unread) Type.headline else Type.body, if (n.doneAt != null) P.label2 else P.label, Modifier.weight(1f), lines = 2)
                T(clock(n.createdAt), Type.sub, P.label2, Modifier.padding(start = 10.dp))
                if (unread) Box(Modifier.padding(start = 8.dp, top = 6.dp).size(9.dp).clip(CircleShape).background(P.blue))
            }
            val line2 = listOf(if (n.doneAt != null) "已完成" else "", n.body).filter { it.isNotBlank() }.joinToString("・")
            if (line2.isNotEmpty()) T(line2, Type.sub, P.label2, Modifier.padding(top = 1.dp), lines = 2)
        }
    }
}

@Composable
private fun NoticeSheet(n: Notice, onClose: () -> Unit) = Sheet(onClose) {
    val c = LocalContext.current
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Badge(n.category.icon, n.category.color, 44.dp)
            Column(Modifier.padding(start = 14.dp)) {
                T(n.category.label, Type.headline)
                T("${day(local(n.createdAt).toLocalDate())} ${clock(n.createdAt)}", Type.sub, P.label2)
            }
        }
        T(n.title, Type.title2)
        if (n.body.isNotBlank()) T(n.body)
        Spacer(Modifier.height(4.dp))
        if (n.link.isNotEmpty()) BigButton("打開連結") {
            runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(n.link))) }; onClose()
        }
        if (n.doneAt == null) {
            BigButton("完成", filled = n.link.isEmpty()) { Store.op("done", n.id); onClose() }
            BigButton("1 小時後提醒我", filled = false) { Store.snooze(n.id, n.title, n.body, 60); onClose() }
        } else BigButton("改回未完成", filled = false) { Store.op("undone", n.id); onClose() }
        BigButton("刪除", filled = false, color = P.red) { Store.op("deleteNotice", n.id); onClose() }
    }
}

// ---- 提醒 ----

private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(TAIPEI).toInstant().toEpochMilli()
private fun draft(): Reminder {
    val h = local(System.currentTimeMillis()).plusHours(1).truncatedTo(ChronoUnit.HOURS)
    return Reminder(UUID.randomUUID().toString(), "", "", at(h.toLocalDate(), h.hour), Repeat.NONE)
}

@Composable
private fun ReminderList(s: State, onAdd: () -> Unit, onEdit: (Reminder) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), listPadding()) {
        item {
            LargeTitle("提醒") {
                Box(Modifier.size(44.dp).clip(CircleShape).background(P.blue).tap("新增提醒", onClick = onAdd).semantics { contentDescription = "新增提醒" }, Alignment.Center) {
                    Icon(painterResource(R.drawable.ic_plus), null, Modifier.size(24.dp), Color.White)
                }
            }
        }
        if (s.reminders.isEmpty()) item {
            Empty(R.drawable.ic_clock, "沒有待提醒的事", "按右上角的＋新增，或直接跟 Claude 說「今晚八點提醒我⋯」。")
        }
        s.reminders.groupBy { local(it.dueAt).toLocalDate() }.forEach { (d, list) ->
            group(day(d), list, { it.id }) { r ->
                Row(Modifier.fillMaxWidth().tap("編輯", onClick = { onEdit(r) }).heightIn(min = 60.dp).padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Badge(R.drawable.ic_clock, P.red)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        T(r.title, lines = 2)
                        val sub = listOf(if (r.repeat == Repeat.NONE) "" else r.repeat.label, r.body).filter { it.isNotBlank() }.joinToString("・")
                        if (sub.isNotEmpty()) T(sub, Type.sub, P.label2, lines = 1)
                    }
                    T(clock(r.dueAt), Type.headline)
                }
            }
        }
    }
}

@Composable
private fun ReminderSheet(r: Reminder, isNew: Boolean, onClose: () -> Unit) = Sheet(onClose) {
    var title by rememberSaveable { mutableStateOf(r.title) }
    var body by rememberSaveable { mutableStateOf(r.body) }
    var repeat by rememberSaveable { mutableIntStateOf(r.repeat.ordinal) }
    val first = remember { minOf(today(), local(r.dueAt).toLocalDate()) }
    var dayIx by rememberSaveable { mutableIntStateOf(ChronoUnit.DAYS.between(first, local(r.dueAt).toLocalDate()).toInt()) }
    var hour by rememberSaveable { mutableIntStateOf(local(r.dueAt).hour) }
    var minute by rememberSaveable { mutableIntStateOf(local(r.dueAt).minute) }
    val days = remember { List(400) { i -> first.plusDays(i.toLong()).let { d -> if (ChronoUnit.DAYS.between(today(), d) in 0..1) day(d) else "${d.monthValue}/${d.dayOfMonth} ${week(d)}" } } }
    val due = at(first.plusDays(dayIx.toLong()), hour, minute)
    val past = due <= System.currentTimeMillis()
    fun set(ms: Long) { local(ms).let { dayIx = ChronoUnit.DAYS.between(first, it.toLocalDate()).toInt(); hour = it.hour; minute = it.minute } }

    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp), Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton("取消", onClick = onClose)
            T(if (isNew) "新增提醒" else "編輯提醒", Type.headline, modifier = Modifier.weight(1f), align = TextAlign.Center)
            TextButton("儲存", bold = true, enabled = title.isNotBlank() && !past) {
                Store.save(r.copy(title = title.trim(), body = body.trim(), dueAt = due, repeat = Repeat.entries[repeat])); onClose()
            }
        }
        Group(color = sheetCard) {
            Field(title, "要提醒什麼？", Modifier.padding(16.dp, 15.dp)) { title = it.take(120) }
            Line()
            Field(body, "備註", Modifier.padding(16.dp, 15.dp)) { body = it.take(800) }
        }
        Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            val now = System.currentTimeMillis()
            val tonight = at(today(), 20)
            Quick("1 小時後") { set(now + 3600_000) }
            Quick(if (tonight > now) "今晚 8 點" else "明晚 8 點") { set(if (tonight > now) tonight else at(today().plusDays(1), 20)) }
            Quick("明早 9 點") { set(at(today().plusDays(1), 9)) }
        }
        Group(color = sheetCard) {
            Box(contentAlignment = Alignment.Center) {
                Box(Modifier.padding(horizontal = 8.dp).fillMaxWidth().height(36.dp).clip(RoundedCornerShape(10.dp)).background(P.fill))
                Row(Modifier.padding(horizontal = 12.dp)) {
                    Wheel(days, dayIx, "日期", Modifier.weight(2f)) { dayIx = it }
                    Wheel(remember { List(24) { "$it 時" } }, hour, "小時", Modifier.weight(1f)) { hour = it }
                    Wheel(remember { List(60) { "%02d 分".format(it) } }, minute, "分鐘", Modifier.weight(1f)) { minute = it }
                }
            }
        }
        if (past) T("這個時間已經過了，請選晚一點。", Type.foot, P.red, Modifier.padding(horizontal = 32.dp))
        Box(Modifier.padding(horizontal = 16.dp)) { Segments(Repeat.entries.map { it.label }, repeat) { repeat = it } }
        if (!isNew) BigButton("刪除提醒", Modifier.padding(horizontal = 16.dp), filled = false, color = P.red) { Store.op("cancelReminder", r.id); onClose() }
    }
}

@Composable
private fun Quick(s: String, onClick: () -> Unit) = Box(
    Modifier.clip(CircleShape).background(sheetCard).tap(onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 14.dp), Alignment.Center,
) { T(s, Type.sub, P.blue) }

// ---- 設定 ----

private fun Context.tryStart(vararg list: Intent) { for (i in list) if (runCatching { startActivity(i) }.isSuccess) return }

@SuppressLint("BatteryLife")
@Composable
private fun SettingsScreen() {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }   // 從系統設定回來時重新讀狀態
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose {} }
    val app = Uri.parse("package:${c.packageName}")
    val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
    var test by remember { mutableStateOf("") }
    var update by remember { mutableStateOf<UpdateInfo?>(null) }
    var upText by remember { mutableStateOf("檢查") }
    var confirmUnpair by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), listPadding()) {
        item { LargeTitle("設定") }
        item {
            SectionHeader("鈴聲")
            Group {
                Category.entries.forEachIndexed { i, cat ->
                    if (i > 0) Line(60.dp)
                    val name = remember(tick) { Notifier.soundName(c, cat) }
                    SettingRow(cat.label, name, cat.icon, cat.color) {
                        c.tryStart(
                            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, cat.key),
                            appInfo,
                        )
                    }
                }
            }
            SectionFooter("點進去後選「聲音」，可以換成手機裡任何鈴聲，也能調震動。")
        }
        item {
            val allowed = remember(tick) { Notifier.canNotify(c) }
            val free = remember(tick) { c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName) }
            SectionHeader("準時收到通知")
            Group {
                SettingRow("通知權限", if (allowed) "已開啟" else "未開啟", valueColor = if (allowed) P.label2 else P.red) {
                    c.tryStart(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName), appInfo)
                }
                Line()
                SettingRow("電池不受限制", if (free) "已設定" else "還沒設定", valueColor = if (free) P.label2 else P.red) {
                    if (free) c.tryStart(appInfo) else c.tryStart(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app), appInfo)
                }
                Line()
                SettingRow("傳一則測試通知", test) {
                    test = "傳送中…"
                    scope.launch {
                        test = try { withContext(Dispatchers.IO) { Store.sendTest() }; "已送出" } catch (e: Exception) { friendly(e) }
                    }
                }
            }
            if (Build.MANUFACTURER.equals("samsung", true))
                SectionFooter("三星手機還要多做一步：手機的「設定 › 電池 › 背景使用限制 › 永不進入休眠的應用程式」，把小通知加進去。")
        }
        item {
            SectionHeader("版本")
            Group {
                val u = update
                SettingRow(if (u == null) "小通知 ${BuildConfig.VERSION_NAME}" else "更新到 ${u.versionName}", upText, titleColor = if (u == null) P.label else P.blue) {
                    scope.launch {
                        try {
                            if (u == null) {
                                upText = "檢查中…"
                                val i = withContext(Dispatchers.IO) { Updater.latest() }
                                if (i.isNewer) { update = i; upText = "下載並安裝" } else upText = "已是最新版"
                            } else if (!c.packageManager.canRequestPackageInstalls()) {
                                upText = "請先允許安裝"
                                c.tryStart(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, app), appInfo)
                            } else {
                                withContext(Dispatchers.IO) { Updater.install(c, Updater.download(c, u) { upText = "下載中 $it%" }) }
                                upText = "安裝中…"
                            }
                        } catch (e: Exception) { upText = friendly(e); update = null }
                    }
                }
            }
            SectionFooter(update?.changelog?.takeIf { it.isNotBlank() } ?: "有新版時會自動在背景更新。")
        }
        item {
            Spacer(Modifier.height(12.dp))
            Group {
                SettingRow(if (confirmUnpair) "再按一次確定解除" else "解除配對", titleColor = P.red, chevron = false) {
                    if (confirmUnpair) scope.launch(Dispatchers.IO) { Store.unpair() } else confirmUnpair = true
                }
            }
            SectionFooter("解除後這支手機不再收到通知，需要新的配對碼才能重新連上。")
        }
    }
}
