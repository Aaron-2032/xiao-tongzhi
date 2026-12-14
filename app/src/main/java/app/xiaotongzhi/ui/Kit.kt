package app.xiaotongzhi.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.xiaotongzhi.Category
import app.xiaotongzhi.R
import kotlinx.coroutines.flow.filterNotNull
import kotlin.math.abs

// ---- 顏色與字級：照 Apple HIG 的系統色、iOS 字級表 ----

class Palette(
    val bg: Color, val card: Color, val sheet: Color, val label: Color, val label2: Color, val label3: Color,
    val line: Color, val fill: Color, val glass: Color, val blue: Color, val red: Color, val orange: Color, val green: Color,
)

private val Light = Palette(
    Color(0xFFF2F2F7), Color.White, Color(0xFFF2F2F7), Color.Black, Color(0xA63C3C43), Color(0x4D3C3C43),
    Color(0x4A3C3C43), Color(0x1F787880), Color(0xB8FFFFFF), Color(0xFF0088FF), Color(0xFFFF383C), Color(0xFFFF8D28), Color(0xFF34C759),
)
private val Dark = Palette(
    Color.Black, Color(0xFF1C1C1E), Color(0xFF1C1C1E), Color.White, Color(0xA6EBEBF5), Color(0x4DEBEBF5),
    Color(0x99545458), Color(0x3D787880), Color(0xA6262629), Color(0xFF0091FF), Color(0xFFFF4245), Color(0xFFFF9230), Color(0xFF30D158),
)
val LocalPalette = staticCompositionLocalOf { Light }
val P: Palette @Composable get() = LocalPalette.current

object Type {
    val largeTitle = TextStyle(fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold)
    val title2 = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
    val headline = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val body = TextStyle(fontSize = 17.sp, lineHeight = 22.sp)
    val sub = TextStyle(fontSize = 15.sp, lineHeight = 20.sp)
    val foot = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val tab = TextStyle(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium)
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val p = if (dark) Dark else Light
    val m = (if (dark) darkColorScheme() else lightColorScheme()).copy(primary = p.blue, background = p.bg, surface = p.card, onSurface = p.label)
    MaterialTheme(colorScheme = m) { CompositionLocalProvider(LocalPalette provides p, content = content) }
}

@Composable
fun T(s: String, style: TextStyle = Type.body, color: Color = P.label, modifier: Modifier = Modifier, lines: Int = Int.MAX_VALUE, align: TextAlign? = null) =
    Text(s, modifier, color, style = style, maxLines = lines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, textAlign = align)

/** 按下時整塊變灰，跟 iOS 清單一樣。 */
@Composable
fun Modifier.tap(label: String? = null, enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val src = remember { MutableInteractionSource() }
    val down by src.collectIsPressedAsState()
    return background(if (down) P.fill else Color.Transparent)
        .clickable(src, null, enabled, onClickLabel = label, role = Role.Button, onClick = onClick)
}

// ---- 清單 ----

private val R26 = 22.dp
fun groupShape(i: Int, n: Int): Shape = RoundedCornerShape(
    topStart = if (i == 0) R26 else 0.dp, topEnd = if (i == 0) R26 else 0.dp,
    bottomStart = if (i == n - 1) R26 else 0.dp, bottomEnd = if (i == n - 1) R26 else 0.dp,
)

@Composable
fun LargeTitle(s: String, trailing: @Composable RowScope.() -> Unit = {}) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 20.dp, end = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically,
) { T(s, Type.largeTitle, modifier = Modifier.weight(1f)); trailing() }

@Composable
fun SectionHeader(s: String) = T(s, Type.sub.copy(fontWeight = FontWeight.SemiBold), P.label2, Modifier.padding(start = 32.dp, end = 32.dp, top = 20.dp, bottom = 8.dp))

@Composable
fun SectionFooter(s: String) = T(s, Type.foot, P.label2, Modifier.padding(horizontal = 32.dp, vertical = 8.dp))

@Composable
fun Group(modifier: Modifier = Modifier, color: Color = P.card, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(R26)).background(color), content = content)

@Composable
fun Line(inset: Dp = 16.dp) = Box(Modifier.padding(start = inset, end = 16.dp).fillMaxWidth().height(0.5.dp).background(P.line))

@Composable
fun SettingRow(
    title: String, value: String = "", icon: Int? = null, tint: Color = P.blue, titleColor: Color = P.label, valueColor: Color = P.label2,
    chevron: Boolean = true, enabled: Boolean = true, onClick: () -> Unit,
) = Row(
    Modifier.fillMaxWidth().tap(enabled = enabled, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) { Badge(icon, tint, 30.dp); Spacer(Modifier.width(14.dp)) }
    T(title, color = titleColor, modifier = Modifier.weight(1f))
    if (value.isNotEmpty()) T(value, color = valueColor, modifier = Modifier.padding(start = 12.dp), lines = 1)
    if (chevron) Icon(painterResource(R.drawable.ic_chevron), null, Modifier.padding(start = 8.dp).size(14.dp), P.label3)
}

@Composable
fun Badge(icon: Int, color: Color, size: Dp = 36.dp) = Box(
    Modifier.size(size).clip(RoundedCornerShape(size * 0.26f)).background(color), Alignment.Center,
) { Icon(painterResource(icon), null, Modifier.size(size * 0.6f), Color.White) }

val Category.icon get() = when (this) {
    Category.MINGGUANG -> R.drawable.ic_box; Category.REMINDER -> R.drawable.ic_clock
    Category.DONE -> R.drawable.ic_check; Category.GENERAL -> R.drawable.ic_bell
}
val Category.color: Color @Composable get() = when (this) {
    Category.MINGGUANG -> P.orange; Category.REMINDER -> P.red; Category.DONE -> P.green; Category.GENERAL -> P.blue
}

@Composable
fun Empty(icon: Int, title: String, text: String) = Column(
    Modifier.fillMaxWidth().padding(start = 40.dp, end = 40.dp, top = 120.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    Icon(painterResource(icon), null, Modifier.size(52.dp), P.label3)
    T(title, Type.title2, align = TextAlign.Center)
    T(text, Type.sub, P.label2, align = TextAlign.Center)
}

// ---- 按鈕 ----

@Composable
fun BigButton(s: String, modifier: Modifier = Modifier, filled: Boolean = true, color: Color = P.blue, enabled: Boolean = true, onClick: () -> Unit) = Box(
    modifier.fillMaxWidth().height(50.dp).alpha(if (enabled) 1f else 0.4f).clip(CircleShape).background(if (filled) color else P.fill).tap(enabled = enabled, onClick = onClick),
    Alignment.Center,
) { T(s, Type.headline, if (filled) Color.White else color) }

@Composable
fun TextButton(s: String, bold: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) = Box(
    Modifier.clip(CircleShape).tap(enabled = enabled, onClick = onClick).heightIn(min = 44.dp).padding(horizontal = 10.dp), Alignment.Center,
) { T(s, if (bold) Type.headline else Type.body, if (enabled) P.blue else P.label3) }

@Composable
fun Segments(options: List<String>, selected: Int, onSelect: (Int) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(CircleShape).background(P.fill).padding(3.dp),
) {
    options.forEachIndexed { i, s ->
        val on = i == selected
        Box(
            Modifier.weight(1f).height(38.dp).then(if (on) Modifier.shadow(1.dp, CircleShape) else Modifier).clip(CircleShape)
                .background(if (on) (if (isSystemInDarkTheme()) Color(0xFF636366) else Color.White) else Color.Transparent)
                .selectable(on, role = Role.RadioButton) { onSelect(i) },
            Alignment.Center,
        ) { T(s, Type.foot.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium), lines = 1) }
    }
}

@Composable
fun Field(value: String, hint: String, modifier: Modifier = Modifier, style: TextStyle = Type.body, options: KeyboardOptions = KeyboardOptions.Default, single: Boolean = false, onChange: (String) -> Unit) =
    BasicTextField(
        value, onChange, modifier.fillMaxWidth().semantics { contentDescription = hint }, textStyle = style.copy(color = P.label), cursorBrush = SolidColor(P.blue),
        keyboardOptions = options, singleLine = single,
        decorationBox = { inner -> Box(contentAlignment = if (style.textAlign == TextAlign.Center) Alignment.Center else Alignment.CenterStart) { if (value.isEmpty()) T(hint, style, P.label3); inner() } },
    )

// ---- 彈出面板 ----

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp), containerColor = P.sheet, scrimColor = Color.Black.copy(alpha = 0.3f),
    dragHandle = { Box(Modifier.padding(top = 6.dp, bottom = 4.dp).size(36.dp, 5.dp).clip(CircleShape).background(P.label3)) }, content = content,
)

/** 面板裡的卡片：深色時比面板再亮一階，才分得出層次。 */
val sheetCard: Color @Composable get() = if (isSystemInDarkTheme()) Color(0xFF2C2C2E) else Color.White

// ---- 滾輪選擇器 ----

@Composable
fun Wheel(items: List<String>, selected: Int, name: String, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val row = 36.dp
    val st = rememberLazyListState(selected)
    val pick by rememberUpdatedState(onSelect)
    LaunchedEffect(selected) { if (!st.isScrollInProgress && st.firstVisibleItemIndex != selected) st.animateScrollToItem(selected) }
    LaunchedEffect(st) {
        snapshotFlow { if (st.isScrollInProgress) null else st.firstVisibleItemIndex }.filterNotNull().collect { pick(it.coerceIn(items.indices)) }
    }
    // 滾到底時不要連面板一起拖走
    val hold = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = available
            override suspend fun onPostFling(consumed: Velocity, available: Velocity) = available
        }
    }
    LazyColumn(
        modifier.height(row * 5).nestedScroll(hold).semantics { contentDescription = "$name ${items[selected]}" },
        st, PaddingValues(vertical = row * 2), flingBehavior = rememberSnapFlingBehavior(st),
    ) {
        items(items.size) { i ->
            val far = abs(i - st.firstVisibleItemIndex)
            Box(Modifier.fillMaxWidth().height(row).alpha(when (far) { 0 -> 1f; 1 -> 0.45f; else -> 0.2f }), Alignment.Center) {
                T(items[i], Type.body.copy(fontSize = 20.sp), lines = 1)
            }
        }
    }
}

// ---- 浮動分頁列（Liquid Glass 的做法：內容從底下透過來並模糊） ----

class Tab(val label: String, val icon: Int, val count: Int = 0)

@Composable
fun GlassTabs(tabs: List<Tab>, selected: Int, onSelect: (Int) -> Unit, barPadding: Modifier, content: @Composable BoxScope.() -> Unit) {
    val back = rememberGraphicsLayer()
    val blur = rememberGraphicsLayer()
    var at by remember { mutableStateOf(Offset.Zero) }
    val glass = P.glass
    val bg = P.bg
    Box(Modifier.fillMaxSize().background(bg)) {
        Box(Modifier.fillMaxSize().drawWithContent { back.record { drawRect(bg); this@drawWithContent.drawContent() }; drawLayer(back) }, content = content)
        // 內容捲到頂端時淡出，不跟手機時間疊在一起
        Box(
            Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars)
                .background(Brush.verticalGradient(0f to bg, 0.75f to bg.copy(alpha = 0.92f), 1f to bg.copy(alpha = 0f))),
        )
        Row(
            barPadding.align(Alignment.BottomCenter).padding(bottom = 10.dp).onGloballyPositioned { at = it.positionInParent() }
                .shadow(16.dp, CircleShape, ambientColor = Color.Black.copy(0.25f), spotColor = Color.Black.copy(0.25f)).clip(CircleShape)
                .drawBehind {
                    if (Build.VERSION.SDK_INT >= 31) {
                        blur.renderEffect = BlurEffect(50f, 50f, TileMode.Clamp)
                        blur.record { translate(-at.x, -at.y) { drawLayer(back) } }
                        drawLayer(blur)
                        drawRect(glass)
                    } else drawRect(glass.copy(alpha = 0.96f))
                }
                .border(0.5.dp, P.line, CircleShape).padding(4.dp),
        ) {
            tabs.forEachIndexed { i, t ->
                val on = i == selected
                Column(
                    Modifier.width(96.dp).height(54.dp).clip(CircleShape).background(if (on) P.fill else Color.Transparent)
                        .selectable(on, role = Role.Tab) { onSelect(i) }
                        .semantics { if (t.count > 0) contentDescription = "${t.label}，${t.count} 則未讀" },
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    Box {
                        Icon(painterResource(t.icon), null, Modifier.size(25.dp), if (on) P.blue else P.label)
                        if (t.count > 0) Box(
                            Modifier.align(Alignment.TopEnd).padding(start = 18.dp).heightIn(min = 16.dp).clip(CircleShape).background(P.red).padding(horizontal = 4.dp), Alignment.Center,
                        ) { T(if (t.count > 99) "99+" else "${t.count}", Type.tab.copy(fontWeight = FontWeight.SemiBold), Color.White) }
                    }
                    T(t.label, Type.tab, if (on) P.blue else P.label)
                }
            }
        }
    }
}
