package com.forest.android.assistant.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.forest.android.assistant.R
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape

/** 各页面共用返回按钮，外框统一为 36dp，贴合标题及副标题文字块高度。 */
@Composable
fun AppBackButton(
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    description: String = "返回"
) {
    Surface(
        modifier = modifier
            .size(36.dp)
            .semantics { contentDescription = description },
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Box(
            Modifier.fillMaxSize().clickable(enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            AppIcon(R.drawable.ic_back, description, Modifier.size(18.dp))
        }
    }
}

/** 紧凑操作胶囊色调：雾蓝主操作、淡雾蓝次要、中性灰或玫瑰红危险操作。 */
enum class PillTone { PRIMARY, SOFT, NEUTRAL, DANGER }

/** 顶栏、卡片和行内共用的紧凑圆角操作胶囊。 */
@Composable
fun CompactActionPill(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tone: PillTone = PillTone.PRIMARY,
    modifier: Modifier = Modifier
) {
    val bg = when {
        !enabled && tone == PillTone.PRIMARY -> Color(AppPalette.SURFACE_CONTAINER)
        tone == PillTone.PRIMARY -> Color(AppPalette.PRIMARY)
        tone == PillTone.SOFT -> Color(AppPalette.PRIMARY_CONTAINER)
        tone == PillTone.DANGER -> Color(AppPalette.ERROR_CONTAINER)
        else -> Color(AppPalette.SURFACE_CONTAINER)
    }
    val fg = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        tone == PillTone.PRIMARY -> Color(AppPalette.ON_PRIMARY)
        tone == PillTone.SOFT -> Color(AppPalette.PRIMARY)
        tone == PillTone.DANGER -> Color(AppPalette.ERROR)
        else -> Color(AppPalette.ON_SURFACE_VARIANT)
    }
    Surface(
        modifier = modifier.heightIn(min = 34.dp).clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = bg,
        contentColor = fg
    ) {
        Box(
            Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                label,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 各 Activity / 页面共用的统一顶栏：对齐 DetailPage（18sp Bold + 12sp + 底线 + 状态栏避让）。 */
@Composable
fun AppTopBar(
    title: String,
    subtitle: String = "",
    onBack: () -> Unit,
    backEnabled: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppBackButton(onClick = onBack, enabled = backEnabled)
                Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
                    Text(
                        title,
                        fontSize = 18.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        letterSpacing = (-0.3).sp
                    )
                    if (subtitle.isNotBlank()) {
                        Text(
                            subtitle,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp)
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** 统一胶囊开关：默认 44×24dp，compact 模式 40×22dp，适配步骤行与表单。 */
@Composable
fun AppPillSwitch(
    checked: Boolean,
    enabled: Boolean = true,
    compact: Boolean = false,
    onCheckedChange: (Boolean) -> Unit
) {
    val width = if (compact) 40.dp else 44.dp
    val height = if (compact) 22.dp else 24.dp
    val thumb = if (compact) 16.dp else 18.dp
    Box(
        Modifier.size(width = width, height = height)
            .clip(RoundedCornerShape(99.dp))
            .background(
                (if (checked) Color(AppPalette.PRIMARY) else Color(0xFFD2DAE5))
                    .copy(alpha = if (enabled) 1f else 0.5f)
            )
            .clickable(enabled = enabled, role = Role.Switch) { onCheckedChange(!checked) }
            .padding(3.dp),
        contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(Modifier.size(thumb).background(Color.White, CircleShape))
    }
}

/** 自动换行胶囊单选组：适合 4 项及以上选项，避免隐藏横向滚动。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WrapChoiceGroup(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    enabled: Boolean = true,
    darkSelected: Boolean = false
) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (value, label) ->
            val active = value == selected
            val bg = when {
                active && darkSelected -> Color(AppPalette.INVERSE_SURFACE)
                active -> Color(AppPalette.PRIMARY_CONTAINER)
                else -> MaterialTheme.colorScheme.surface
            }
            val border = when {
                active && darkSelected -> Color(AppPalette.INVERSE_SURFACE)
                active -> Color(AppPalette.PRIMARY)
                else -> MaterialTheme.colorScheme.outlineVariant
            }
            val fg = when {
                active && darkSelected -> Color.White
                active -> Color(AppPalette.ON_PRIMARY_CONTAINER)
                else -> Color(AppPalette.ON_SURFACE_VARIANT)
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = bg,
                border = BorderStroke(if (active && !darkSelected) 1.5.dp else 1.dp, border),
                modifier = Modifier.heightIn(min = 32.dp)
                    .clip(RoundedCornerShape(50))
                    .selectable(selected = active, enabled = enabled, role = Role.RadioButton) { onSelect(value) }
            ) {
                Box(
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = fg.copy(alpha = if (enabled) 1f else 0.5f),
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/** 详情流程共用的全屏容器：保留返回栈，表单可滚动，操作区避让键盘和系统栏。 */
@Composable
fun DetailPage(
    title: String,
    subtitle: String = "",
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    footer: @Composable ColumnScope.() -> Unit = {},
    scrollable: Boolean = true,
    compact: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 60.dp)
                                .padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AppBackButton(onClick = onBack)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(
                                    title,
                                    fontSize = 18.sp,
                                    lineHeight = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    letterSpacing = (-0.3).sp
                                )
                                if (subtitle.isNotBlank()) {
                                    Text(
                                        subtitle,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 1.dp)
                                    )
                                }
                            }
                            actions()
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Column(
                        Modifier.widthIn(max = 840.dp).fillMaxWidth()
                            .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier.fillMaxHeight())
                            .padding(horizontal = 18.dp, vertical = if (compact) 10.dp else 12.dp),
                        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp),
                        content = content
                    )
                }
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp), content = footer)
                }
            }
        }
    }
}

@Composable
fun PrimaryAction(label: String, enabled: Boolean = true, icon: Int = 0, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).heightIn(min = 48.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(AppPalette.PRIMARY),
            contentColor = Color(AppPalette.ON_PRIMARY)
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
    ) {
        if (icon != 0) {
            AppIcon(icon, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SectionLabel(title: String, compact: Boolean = false, trailing: String = "") {
    if (trailing.isBlank()) {
        Text(
            title,
            modifier = Modifier.padding(start = 2.dp, top = if (compact) 6.dp else 10.dp, bottom = 2.dp),
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    } else {
        Row(
            Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = if (compact) 6.dp else 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                modifier = Modifier.weight(1f),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                trailing,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
fun IconTile(
    icon: Int,
    warm: Boolean = false,
    danger: Boolean = false,
    blue: Boolean = false,
    success: Boolean = false
) {
    // 图标底色按语义分组：沙色对应定时，雾蓝对应流程，灰蓝对应脚本，淡绿对应就绪/成功，淡红对应删除。
    val bg = when {
        danger -> AppPalette.ERROR_CONTAINER
        success -> AppPalette.SECONDARY_CONTAINER
        warm -> AppPalette.SAND_CONTAINER
        blue -> AppPalette.BLUE_CONTAINER
        else -> AppPalette.PRIMARY_CONTAINER
    }
    val fg = when {
        danger -> AppPalette.ERROR
        success -> AppPalette.SUCCESS
        warm -> AppPalette.ON_SAND_CONTAINER
        blue -> AppPalette.BLUE
        else -> AppPalette.PRIMARY
    }
    Surface(color = Color(bg), contentColor = Color(fg), shape = RoundedCornerShape(12.dp)) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            AppIcon(icon, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
fun StatusBadge(label: String, warning: Boolean = false, error: Boolean = false) {
    // 中性数量和任务类型使用雾蓝，只有明确的运行结果使用成功色。
    val success = Regex("已开启|成功|已完成|运行中|正在执行|就绪|已导入|实时").containsMatchIn(label)
    val attention = warning || label.contains("需更新") || label.contains("待设置")
    val bg = when {
        error -> AppPalette.ERROR_CONTAINER
        attention -> AppPalette.AMBER_CONTAINER
        success -> AppPalette.SECONDARY_CONTAINER
        else -> AppPalette.PRIMARY_CONTAINER
    }
    val fg = when {
        error -> AppPalette.ERROR
        attention -> AppPalette.TERTIARY
        success -> AppPalette.SUCCESS
        else -> AppPalette.PRIMARY
    }
    Surface(color = Color(bg), contentColor = Color(fg), shape = RoundedCornerShape(50)) {
        Text(
            label,
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

/** 设置与详情页通用行：左侧图标，中间标题/说明，右侧自定义尾部或箭头。 */
@Composable
fun DesignRow(
    title: String,
    description: String,
    icon: Int,
    enabled: Boolean = true,
    trailing: @Composable (() -> Unit)? = null,
    compact: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val iconBg = if (danger) AppPalette.ERROR_CONTAINER else AppPalette.SURFACE_CONTAINER
    val iconFg = if (danger) AppPalette.ERROR else AppPalette.ON_SURFACE_VARIANT
    val titleColor = if (danger) Color(AppPalette.ERROR) else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = if (compact) 58.dp else 68.dp)
            .padding(horizontal = 14.dp, vertical = if (compact) 10.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(color = Color(iconBg), contentColor = Color(iconFg), shape = RoundedCornerShape(10.dp)) {
            Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                AppIcon(icon, modifier = Modifier.size(18.dp))
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                title,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = titleColor.copy(alpha = if (enabled) 1f else .45f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (description.isNotBlank()) {
                Text(
                    description,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            trailing()
        } else {
            CompositionLocalProvider(LocalContentColor provides Color(AppPalette.OUTLINE)) {
                AppIcon(R.drawable.ic_arrow, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** 精简可交互深藏青指挥舱：权限健康状态直达。 */
@Composable
fun WorkspaceCommandCard(
    readyCount: Int,
    running: Boolean,
    onOpenPermissions: () -> Unit,
    modifier: Modifier = Modifier
) {
    val permOk = readyCount >= 3
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = Color(AppPalette.INVERSE_SURFACE),
        shadowElevation = 6.dp
    ) {
        Box(Modifier.fillMaxWidth()) {
            Canvas(Modifier.matchParentSize()) {
                drawCircle(
                    color = Color.White.copy(alpha = .08f),
                    radius = 74.dp.toPx(),
                    center = Offset(size.width - 18.dp.toPx(), -18.dp.toPx()),
                    style = Stroke(1.dp.toPx())
                )
            }
            Row(
                Modifier.fillMaxWidth()
                    .clickable(onClick = onOpenPermissions)
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    Modifier.size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(AppPalette.SAND_CONTAINER).copy(alpha = 0.16f))
                        .border(1.dp, Color(AppPalette.INVERSE_ACCENT).copy(alpha = 0.35f), RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_brand_mark),
                        contentDescription = null,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Column(Modifier.weight(1f)) {
                    val badgeBg = if (permOk) Color(0xFF7DD3B0).copy(alpha = 0.16f)
                    else Color(AppPalette.INVERSE_ACCENT).copy(alpha = 0.20f)
                    val badgeFg = if (permOk) Color(0xFFC7DFD2) else Color(AppPalette.INVERSE_ACCENT)
                    Row(
                        Modifier.clip(RoundedCornerShape(50))
                            .background(badgeBg)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(Modifier.size(6.dp).background(badgeFg, CircleShape))
                        Text(
                            if (permOk) "权限已就绪 3/3" else "待开启权限 $readyCount/3",
                            color = badgeFg,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                    Text(
                        if (running) "队列正在后台运行中" else "把重复动作，交给雕雕",
                        color = Color(AppPalette.INVERSE_SUBTLE),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 5.dp, start = 2.dp)
                    )
                }
                CompositionLocalProvider(LocalContentColor provides Color(AppPalette.INVERSE_SUBTLE)) {
                    AppIcon(R.drawable.ic_arrow, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** 兼容旧引用的默认工作台主视觉。 */
@Composable
fun TaskWorkspaceHero() {
    HeroCard(
        overline = "A LITTLE LESS REPETITION",
        title = "把琐事，交给雕雕。",
        description = "让每一个重复动作，都有条不紊。",
        action = "任务空间已就绪"
    )
}

/** 首页深色主视觉卡片。 */
@Composable
fun HeroCard(overline: String, title: String, description: String, action: String) {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color(AppPalette.INVERSE_SURFACE))) {
        Canvas(Modifier.matchParentSize()) {
            drawCircle(
                Color.White.copy(alpha = .10f),
                82.dp.toPx(),
                Offset(size.width - 26.dp.toPx(), -20.dp.toPx()),
                style = Stroke(1.dp.toPx())
            )
        }
        Image(
            painter = painterResource(R.drawable.ic_brand_mark),
            contentDescription = null,
            modifier = Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 18.dp).size(54.dp)
        )
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp)) {
            Text(
                overline,
                color = Color(AppPalette.INVERSE_SUBTLE),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                letterSpacing = 1.2.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                title,
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 27.sp,
                modifier = Modifier.padding(top = 6.dp, bottom = 4.dp, end = 62.dp)
            )
            Text(
                description,
                color = Color(AppPalette.INVERSE_ON_SURFACE),
                fontSize = 12.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(end = 62.dp)
            )
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(color = Color.White.copy(alpha = .08f), shape = RoundedCornerShape(50)) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).background(Color(0xFFC7DFD2), CircleShape))
                        Text(action, Modifier.padding(start = 6.dp), color = Color(0xFFC7DFD2), fontSize = 12.sp, lineHeight = 16.sp)
                    }
                }
            }
        }
    }
}

/** 悬浮药丸底栏：工作台 / 资源库 / 日志 / 我的。 */
@Composable
fun AppBottomNavigation(
    selected: Int,
    permissionAttention: Boolean = false,
    onSelect: (Int) -> Unit
) {
    val tabs = listOf(
        "工作台" to R.drawable.ic_nav_tasks,
        "资源库" to R.drawable.ic_market,
        "日志" to R.drawable.ic_tool_log,
        "我的" to R.drawable.ic_nav_settings
    )
    Box(
        Modifier.fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
                tabs.forEachIndexed { index, (title, icon) ->
                    val active = selected == index
                    val contentColor = if (active) Color(AppPalette.PRIMARY) else Color(AppPalette.ON_SURFACE_VARIANT)
                    Column(
                        Modifier.weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .selectable(active, role = Role.Tab, onClick = { onSelect(index) })
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            Modifier.size(width = 44.dp, height = 28.dp)
                                .background(
                                    if (active) Color(AppPalette.PRIMARY_CONTAINER) else Color.Transparent,
                                    RoundedCornerShape(12.dp)
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            CompositionLocalProvider(LocalContentColor provides contentColor) {
                                AppIcon(icon, modifier = Modifier.size(19.dp))
                            }
                            if (index == 3 && permissionAttention) {
                                Box(
                                    Modifier.align(Alignment.TopEnd)
                                        .offset(x = 2.dp, y = (-1).dp)
                                        .size(7.dp)
                                        .background(Color(AppPalette.TERTIARY), CircleShape)
                                )
                            }
                        }
                        Text(
                            title,
                            Modifier.padding(top = 2.dp),
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = contentColor,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** 全局运行态灵动浮岛：运行或暂停时悬浮于 App 底栏上方。 */
@Composable
fun LiveRunnerDock(
    taskName: String,
    progress: String?,
    paused: Boolean,
    elapsedSec: Long,
    onOpenLogs: () -> Unit,
    onTogglePause: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dotColor = if (paused) Color(AppPalette.INVERSE_ACCENT) else Color(0xFF7DD3B0)
    val mm = elapsedSec / 60L
    val ss = elapsedSec % 60L
    val timeText = "%02d:%02d".format(mm, ss)
    val title = if (!progress.isNullOrBlank()) "[$progress] $taskName" else taskName
    Surface(
        modifier = modifier.widthIn(max = 520.dp).fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = Color(AppPalette.INVERSE_SURFACE),
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenLogs)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(Modifier.size(9.dp).background(dotColor, CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        color = Color.White,
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "${if (paused) "已暂停" else "运行中"} · $timeText · 点此看日志",
                        color = Color(AppPalette.INVERSE_SUBTLE),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (paused) Color(AppPalette.PRIMARY) else Color.White.copy(alpha = 0.16f),
                contentColor = Color.White
            ) {
                Box(
                    Modifier.heightIn(min = 34.dp)
                        .clickable(onClick = onTogglePause)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (paused) "继续" else "暂停", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(AppPalette.ERROR),
                contentColor = Color(AppPalette.ON_ERROR)
            ) {
                Box(
                    Modifier.heightIn(min = 34.dp)
                        .clickable(onClick = onStop)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("停止", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
fun EmptyState(title: String, description: String, icon: Int, action: String? = null, onClick: () -> Unit = {}) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            color = Color(AppPalette.PRIMARY_CONTAINER),
            contentColor = Color(AppPalette.PRIMARY),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.rotate(-4f)
        ) {
            Box(Modifier.size(74.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.rotate(4f)) { AppIcon(icon, modifier = Modifier.size(32.dp)) }
            }
        }
        Text(
            title,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 18.dp, bottom = 8.dp)
        )
        Text(
            description,
            textAlign = TextAlign.Center,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 18.dp)
        )
        if (action != null) {
            Button(
                onClick = onClick,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) { Text(action, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
fun ChoiceCard(
    title: String,
    description: String,
    selected: Boolean,
    enabled: Boolean = true,
    icon: Int = 0,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) Color(AppPalette.PRIMARY_CONTAINER) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            if (selected) 1.5.dp else 1.dp,
            if (selected) Color(AppPalette.PRIMARY) else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            Modifier.fillMaxWidth()
                .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
                .padding(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 11.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != 0) {
                Surface(
                    color = if (selected) MaterialTheme.colorScheme.surface else Color(AppPalette.SURFACE_CONTAINER),
                    contentColor = if (selected) Color(AppPalette.PRIMARY) else Color(AppPalette.ON_SURFACE_VARIANT),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.padding(end = 12.dp)
                ) {
                    Box(Modifier.size(if (compact) 36.dp else 40.dp), contentAlignment = Alignment.Center) {
                        AppIcon(icon, modifier = Modifier.size(if (compact) 18.dp else 20.dp))
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                if (description.isNotBlank()) {
                    Text(
                        description,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
            Box(
                Modifier.padding(start = 8.dp).size(18.dp)
                    .background(if (selected) Color(AppPalette.PRIMARY) else Color.Transparent, CircleShape)
                    .border(
                        1.5.dp,
                        if (selected) Color(AppPalette.PRIMARY) else MaterialTheme.colorScheme.outline,
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (selected) Box(Modifier.size(6.dp).background(Color.White, CircleShape))
            }
        }
    }
}

/** 底部弹层统一使用 40×4 精致拖拽手柄。 */
@Composable
fun AppSheetDragHandle() {
    Box(
        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(width = 40.dp, height = 4.dp)
                .background(Color(AppPalette.OUTLINE_VARIANT), RoundedCornerShape(99.dp))
        )
    }
}

/** 通用 24dp 顶部圆角表单底部抽屉：单手下半屏操作更顺畅。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormBottomSheet(
    title: String,
    subtitle: String = "",
    onDismiss: () -> Unit,
    busy: Boolean = false,
    footer: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { AppSheetDragHandle() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
                    if (subtitle.isNotBlank()) {
                        Text(
                            subtitle,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
                Box(
                    Modifier.size(32.dp)
                        .clip(CircleShape)
                        .background(Color(AppPalette.SURFACE_CONTAINER))
                        .clickable(enabled = !busy, role = Role.Button, onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) {
                    Text("✕", fontSize = 13.sp, color = Color(AppPalette.ON_SURFACE_VARIANT))
                }
            }
            Spacer(Modifier.height(12.dp))
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content
            )
            Spacer(Modifier.height(6.dp))
            footer()
            Spacer(Modifier.height(10.dp))
        }
    }
}

/** 底部操作面板：替代系统 AlertDialog，统一标题、列表行、圆角与背景。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionSheet(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { AppSheetDragHandle() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 18.dp)) {
            Text(title, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            content()
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("关闭", fontSize = 14.sp) }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** 分段切换：任务 / 任务分组 / 资源库等视图共用，选中项浮起为白色卡片。 */
@Composable
fun SegmentedTabs(options: List<String>, selectedIndex: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    Row(
        modifier.fillMaxWidth().height(38.dp)
            .background(Color(AppPalette.SURFACE_CONTAINER), RoundedCornerShape(14.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEachIndexed { index, label ->
            val active = index == selectedIndex
            Surface(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                shape = RoundedCornerShape(10.dp),
                color = if (active) Color(AppPalette.SURFACE) else Color.Transparent,
                shadowElevation = if (active) 1.dp else 0.dp
            ) {
                Box(
                    Modifier.fillMaxSize().selectable(active, role = Role.Tab) { onSelect(index) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) Color(AppPalette.ON_SURFACE) else Color(AppPalette.ON_SURFACE_VARIANT)
                    )
                }
            }
        }
    }
}

/** 白色轻浮圆角列表容器。 */
@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 1.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(content = content)
    }
}

/** 兼容入口：雾蓝市场横幅。 */
@Composable
fun MarketBanner(title: String, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(Color(AppPalette.PRIMARY_CONTAINER))
            .border(1.dp, Color(0xFFD9E3EF), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick).padding(15.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(color = Color(AppPalette.SECONDARY_CONTAINER), contentColor = Color(AppPalette.SUCCESS), shape = RoundedCornerShape(12.dp)) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { AppIcon(R.drawable.ic_code, modifier = Modifier.size(20.dp)) }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(description, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 3.dp))
        }
        AppIcon(R.drawable.ic_arrow, modifier = Modifier.size(16.dp))
    }
}

/** 设计稿表单字段：标签在上，输入框圆角 12，说明文字在下；可选占位提示与右置单位后缀。 */
@Composable
fun DesignField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    hint: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
    modifier: Modifier = Modifier,
    error: String? = null,
    compact: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else 5,
    placeholder: String = "",
    suffix: String = ""
) {
    Column(modifier.fillMaxWidth().padding(vertical = if (compact) 0.dp else 2.dp)) {
        if (label.isNotBlank()) {
            Text(label, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Box(
            Modifier.fillMaxWidth().padding(top = if (label.isNotBlank()) 6.dp else 0.dp)
                .heightIn(min = if (!singleLine) 76.dp else if (compact) 42.dp else 44.dp)
                .background(MaterialTheme.colorScheme.background, RoundedCornerShape(12.dp))
                .border(
                    1.dp,
                    if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(12.dp)
                )
                .padding(horizontal = 12.dp, vertical = if (compact) 10.dp else 11.dp),
            contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top
            ) {
                Box(Modifier.weight(1f)) {
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        singleLine = singleLine,
                        maxLines = maxLines,
                        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                        visualTransformation = visualTransformation,
                        textStyle = TextStyle(
                            fontSize = 14.sp,
                            lineHeight = if (compact) 18.sp else TextUnit.Unspecified,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(Color(AppPalette.PRIMARY)),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            if (value.isEmpty() && placeholder.isNotBlank()) {
                                Text(
                                    placeholder,
                                    fontSize = 14.sp,
                                    lineHeight = if (compact) 18.sp else TextUnit.Unspecified,
                                    color = Color(AppPalette.OUTLINE),
                                    maxLines = if (singleLine) 1 else maxLines,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            inner()
                        }
                    )
                }
                if (suffix.isNotBlank()) {
                    Text(
                        suffix,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
            }
        }
        if (error != null || hint.isNotBlank()) {
            Text(
                error ?: hint,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 5.dp, start = 2.dp)
            )
        }
    }
}

/** 页面说明统一使用雾蓝浅底，警告和错误单独传达状态。 */
@Composable
fun InfoNotice(text: String, warning: Boolean = false, error: Boolean = false, compact: Boolean = false) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(vertical = if (compact) 2.dp else 4.dp)
            .background(
                Color(when {
                    error -> AppPalette.ERROR_CONTAINER
                    warning -> AppPalette.AMBER_CONTAINER
                    else -> AppPalette.PRIMARY_CONTAINER
                }),
                RoundedCornerShape(14.dp)
            )
            .padding(horizontal = 14.dp, vertical = if (compact) 9.dp else 12.dp),
        fontSize = 12.sp,
        lineHeight = 18.sp,
        color = Color(when {
            error -> AppPalette.ERROR
            warning -> AppPalette.TERTIARY
            else -> AppPalette.ON_SURFACE_VARIANT
        })
    )
}

/** 内容块和统计条复用于运行结果、更新、录制摘要等状态页。 */
@Composable
fun ContentBlock(
    title: String,
    compact: Boolean = false,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    SectionCard {
        Column(
            Modifier.padding(if (compact) 14.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
fun MetricStrip(items: List<Pair<String, String>>) {
    Column(Modifier.padding(vertical = 8.dp)) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
            items.forEachIndexed { index, (value, label) ->
                if (index > 0) Box(Modifier.height(36.dp).width(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
                Column(Modifier.weight(1f).padding(start = if (index > 0) 14.dp else 0.dp)) {
                    Text(value, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
                    Text(
                        label,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
fun SecondaryAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).heightIn(min = 48.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(AppPalette.SURFACE_CONTAINER),
            contentColor = Color(AppPalette.ON_SURFACE_VARIANT)
        )
    ) {
        Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 有副作用的操作先展示底部确认；取消和主操作始终各占一半宽度。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfirmActionSheet(
    title: String,
    message: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    danger: Boolean = false,
    busy: Boolean = false,
    cancelLabel: String = "取消",
    enabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit = {}
) {
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { AppSheetDragHandle() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(
                message,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 10.dp, bottom = 10.dp)
            )
            content()
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) { SecondaryAction(cancelLabel, !busy, onDismiss) }
                Box(Modifier.weight(1f)) {
                    Button(
                        onClick = onConfirm,
                        enabled = !busy && enabled,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).heightIn(min = 48.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(if (danger) AppPalette.ERROR_CONTAINER else AppPalette.PRIMARY),
                            contentColor = Color(if (danger) AppPalette.ERROR else AppPalette.ON_PRIMARY)
                        )
                    ) {
                        Text(confirmLabel, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}
