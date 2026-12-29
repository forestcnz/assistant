package com.forest.android.assistant.ui.main

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forest.android.assistant.MainActivity
import com.forest.android.assistant.R
import com.forest.android.assistant.core.engine.ScriptRunner
import com.forest.android.assistant.ui.*
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape
import kotlinx.coroutines.launch

/** 运行日志页：级别胶囊、关键字搜索、语义左侧色条轻卡与自动滚底。 */

@Composable
internal fun MainActivity.LogsTab(logs: List<ScriptRunner.LogEntry>) {
    var filter by rememberSaveable { mutableStateOf("全部") }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var jumpSignal by remember { mutableIntStateOf(0) }

    val q = searchQuery.trim()
    val filtered = remember(logs, filter, q) {
        logs.filter { entry ->
            val matchLevel = when (filter) {
                "INFO" -> entry.level == 'I' || entry.level == 'D'
                "WARN" -> entry.level == 'W'
                "ERROR" -> entry.level == 'E'
                else -> true
            }
            if (!matchLevel) false
            else if (q.isEmpty()) true
            else entry.msg.contains(q, ignoreCase = true) || entry.time.contains(q, ignoreCase = true)
        }
    }

    Column(Modifier.fillMaxSize()) {
        PageHeading(
            title = "运行日志",
            subtitle = "共 ${filtered.size} 条实时输出",
            compact = true,
            actions = {
                if (logs.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Box(
                            Modifier.heightIn(min = 34.dp)
                                .clickable { ScriptRunner.clearLogs() }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("清空", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color(AppPalette.PRIMARY))
                        }
                    }
                }
            }
        )
        Column(
            Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 40.dp)
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompositionLocalProvider(LocalContentColor provides Color(AppPalette.ON_SURFACE_VARIANT)) {
                    AppIcon(R.drawable.ic_search, null, Modifier.size(16.dp))
                }
                Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(Color(AppPalette.PRIMARY)),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        decorationBox = { inner ->
                            if (searchQuery.isEmpty()) {
                                Text("筛选日志关键字…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            inner()
                        }
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Text(
                        "清空",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color(AppPalette.PRIMARY),
                        modifier = Modifier.clickable { searchQuery = "" }.padding(4.dp)
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("全部", "INFO", "WARN", "ERROR").forEach { item ->
                    val active = filter == item
                    Box(
                        Modifier.heightIn(min = 32.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (active) Color(AppPalette.INVERSE_SURFACE) else MaterialTheme.colorScheme.surface)
                            .border(
                                1.dp,
                                if (active) Color(AppPalette.INVERSE_SURFACE) else MaterialTheme.colorScheme.outlineVariant,
                                RoundedCornerShape(50)
                            )
                            .clickable { filter = item }
                            .padding(horizontal = 13.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            item,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (active) Color.White else Color(AppPalette.ON_SURFACE_VARIANT)
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Surface(color = Color(AppPalette.SECONDARY_CONTAINER), contentColor = Color(AppPalette.SUCCESS), shape = RoundedCornerShape(50)) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).background(Color(AppPalette.SUCCESS), CircleShape))
                        Text("实时", Modifier.padding(start = 5.dp), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            if (filtered.isEmpty()) {
                EmptyState(
                    if (logs.isEmpty()) "安静，等待下一次开始" else "没有匹配的日志",
                    "任务运行后的输出会实时出现在这里。",
                    R.drawable.ic_tool_log
                )
            } else {
                LogPanel(filtered, Modifier.fillMaxWidth().weight(1f), jumpSignal)
                Button(
                    onClick = { jumpSignal++ },
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp).heightIn(min = 42.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(AppPalette.SURFACE_CONTAINER),
                        contentColor = Color(AppPalette.ON_SURFACE_VARIANT)
                    )
                ) {
                    Text("回到最新", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun MainActivity.LogPanel(
    logs: List<ScriptRunner.LogEntry>,
    modifier: Modifier = Modifier.fillMaxWidth().height(200.dp),
    jumpSignal: Int = 0
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var followTail by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(jumpSignal) {
        if (logs.isNotEmpty()) {
            followTail = true
            listState.scrollToItem(logs.lastIndex)
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
            .collect { (scrolling, hasMore) -> if (scrolling) followTail = !hasMore }
    }
    LaunchedEffect(logs) {
        if (logs.isNotEmpty() && followTail) listState.scrollToItem(logs.size - 1)
    }
    Box(modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = if (followTail) 8.dp else 56.dp)
        ) {
            items(logs, key = { it.id }) { entry ->
                val levelColor = when (entry.level) {
                    'E' -> Color(AppPalette.ERROR)
                    'W' -> Color(AppPalette.TERTIARY)
                    'D' -> Color(AppPalette.ON_SURFACE_VARIANT)
                    else -> Color(AppPalette.SUCCESS)
                }
                val levelLabel = when (entry.level) {
                    'E' -> "ERROR"
                    'W' -> "WARN"
                    'D' -> "DEBUG"
                    else -> "INFO"
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 1.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(12.dp)) {
                        Box(
                            Modifier.width(3.dp).fillMaxHeight()
                                .background(levelColor, RoundedCornerShape(99.dp))
                        )
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    entry.time,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    levelLabel,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = levelColor,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            Text(
                                text = entry.msg,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                                color = if (entry.level == 'E') Color(AppPalette.ERROR) else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
            }
        }
        if (!followTail) {
            Button(
                onClick = {
                    followTail = true
                    scope.launch { if (logs.isNotEmpty()) listState.scrollToItem(logs.lastIndex) }
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
            ) { Text("回到最新", fontSize = 12.sp) }
        }
    }
}
