package com.forest.android.assistant.ui.main

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forest.android.assistant.MainActivity
import com.forest.android.assistant.R
import com.forest.android.assistant.core.engine.ScriptRunner
import com.forest.android.assistant.core.flow.FlowCompiler
import com.forest.android.assistant.core.recording.RecordingService
import com.forest.android.assistant.core.task.TaskManager
import com.forest.android.assistant.core.task.TaskOrder
import com.forest.android.assistant.editFlow
import com.forest.android.assistant.editTask
import com.forest.android.assistant.ui.*
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape
import com.forest.android.assistant.ui.AppToast as Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 工作台：精简深藏青指挥舱、搜索筛选、独立轻浮任务卡片、分组视图与扩展 FAB。 */

@Composable
internal fun MainActivity.TaskWorkspace(runState: ScriptRunner.RunState) {
    var groupsSelected by rememberSaveable { mutableStateOf(false) }
    var groupCreateSignal by rememberSaveable { mutableStateOf(0) }
    val pages = rememberSaveableStateHolder()
    val readyCount = listOf(a11yEnabled, overlayGranted, captureReady).count { it }
    val commandCard: @Composable () -> Unit = {
        WorkspaceCommandCard(
            readyCount = readyCount,
            running = runState.running,
            onOpenPermissions = { showPermissionsPage = true }
        )
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            PageHeading(
                title = "工作台",
                subtitle = "雕雕助手 · 轻触任务即可配置与编排",
                compact = true,
                actions = {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Box(
                            Modifier.size(36.dp).clickable {
                                resourceHubTab = 2
                                mainTab = 1
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            AppIcon(R.drawable.ic_more, "备份与维护", Modifier.size(19.dp))
                        }
                    }
                }
            )
            Box(Modifier.weight(1f)) {
                pages.SaveableStateProvider(false) {
                    RetainedManagementPage(visible = !groupsSelected) {
                        TaskListSection(
                            runState = runState,
                            modifier = Modifier.fillMaxSize(),
                            headerCard = commandCard,
                            onSwitchToGroups = { groupsSelected = true }
                        )
                    }
                }
                pages.SaveableStateProvider(true) {
                    RetainedManagementPage(visible = groupsSelected) {
                        TaskGroupsPage(
                            lifecycle = lifecycle,
                            modifier = Modifier.fillMaxSize(),
                            onSwitchToTasks = { groupsSelected = false },
                            createSignal = groupCreateSignal,
                            onOpenTask = { menuTask = it },
                            headerCard = commandCard
                        )
                    }
                }
            }
        }

        // 精简胶囊主按钮：随全部任务 / 任务分组切换文案与动作。
        Surface(
            shape = RoundedCornerShape(50),
            color = Color(AppPalette.PRIMARY),
            contentColor = Color(AppPalette.ON_PRIMARY),
            shadowElevation = 4.dp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 12.dp)
        ) {
            Row(
                Modifier
                    .height(40.dp)
                    .clickable { if (groupsSelected) groupCreateSignal++ else showCreateDialog = true }
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                AppIcon(R.drawable.ic_add, null, Modifier.size(16.dp))
                Text(
                    if (groupsSelected) "新建分组" else "新建任务",
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

/** 保留两页的组合、数据和滚动状态；未放置的页面不绘制，也不接收点击。 */
@Composable
private fun MainActivity.RetainedManagementPage(visible: Boolean, content: @Composable () -> Unit) {
    Layout(modifier = Modifier.fillMaxSize(), content = { Box(Modifier.fillMaxSize()) { content() } }) { children, constraints ->
        val page = children.single().measure(constraints)
        layout(page.width, page.height) { if (visible) page.placeRelative(0, 0) }
    }
}

@Composable
private fun MainActivity.TaskListSection(
    runState: ScriptRunner.RunState,
    modifier: Modifier = Modifier,
    headerCard: @Composable () -> Unit,
    onSwitchToGroups: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current

    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var filterMode by rememberSaveable { mutableIntStateOf(0) } // 0=全部 1=流程 2=脚本 3=定时

    // 拖动期间只改预览顺序，松手后一次保存；每秒的列表刷新不会打断拖动。
    var orderDraft by remember { mutableStateOf<List<String>?>(null) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragRevision by remember { mutableStateOf(0L) }
    var pointerY by remember { mutableFloatStateOf(0f) }
    var listTop by remember { mutableFloatStateOf(0f) }

    val visualMap = remember(tasks, taskMetadataVersion) {
        tasks.associate { it.name to FlowCompiler.isVisual(this, it.name) }
    }
    val tasksByName = tasks.associateBy { it.name }
    val allNames = orderDraft ?: tasks.map { it.name }
    val isFiltering = searchQuery.isNotBlank() || filterMode != 0

    val displayedNames = remember(allNames, searchQuery, filterMode, visualMap, schedules, taskSubtitles) {
        val q = searchQuery.trim()
        allNames.filter { name ->
            val isVisual = visualMap[name] == true
            val hasSchedule = schedules.containsKey(name)
            val passFilter = when (filterMode) {
                1 -> isVisual
                2 -> !isVisual
                3 -> hasSchedule
                else -> true
            }
            if (!passFilter) return@filter false
            if (q.isEmpty()) true
            else name.contains(q, ignoreCase = true) ||
                taskSubtitles[name].orEmpty().contains(q, ignoreCase = true)
        }
    }

    val latestNames by rememberUpdatedState(allNames)
    val latestTasks by rememberUpdatedState(tasks)

    fun reorderAtPointer() {
        val name = dragging ?: return
        val from = latestNames.indexOf(name)
        val hit = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { pointerY >= it.offset && pointerY < it.offset + it.size } ?: return
        val to = latestNames.indexOf(hit.key as? String)
        if (from >= 0 && to >= 0 && from != to) {
            orderDraft = latestNames.toMutableList().apply { add(to, removeAt(from)) }
        }
    }

    LaunchedEffect(dragging) {
        if (dragging != null) while (true) {
            val info = listState.layoutInfo
            val edge = 100f
            val delta = when {
                pointerY < info.viewportStartOffset + edge -> -12f
                pointerY > info.viewportEndOffset - edge -> 12f
                else -> 0f
            }
            if (delta != 0f) {
                listState.scrollBy(delta)
                reorderAtPointer()
            }
            delay(16)
        }
    }
    LaunchedEffect(tasks) { if (dragging == null) orderDraft = null }

    LazyColumn(
        modifier = modifier.fillMaxWidth().onGloballyPositioned { listTop = it.positionInRoot().y },
        state = listState,
        contentPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "__hero__") {
            headerCard()
        }
        item(key = "__controls__") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SegmentedTabs(
                        options = listOf("全部任务 ${tasks.size}", "任务分组"),
                        selectedIndex = 0,
                        modifier = Modifier.weight(1f)
                    ) { if (it == 1) onSwitchToGroups() }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (searchOpen || searchQuery.isNotBlank()) Color(AppPalette.PRIMARY_CONTAINER)
                        else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (searchOpen || searchQuery.isNotBlank()) Color(AppPalette.PRIMARY).copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.outlineVariant
                        )
                    ) {
                        Box(
                            Modifier.size(38.dp).clickable {
                                searchOpen = !searchOpen
                                if (!searchOpen) searchQuery = ""
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            CompositionLocalProvider(
                                LocalContentColor provides if (searchOpen || searchQuery.isNotBlank())
                                    Color(AppPalette.PRIMARY) else Color(AppPalette.ON_SURFACE_VARIANT)
                            ) {
                                AppIcon(R.drawable.ic_search, "搜索任务", Modifier.size(18.dp))
                            }
                        }
                    }
                }
                if (searchOpen || searchQuery.isNotBlank()) {
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = 42.dp)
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
                                        Text(
                                            "搜索任务名称或描述…",
                                            fontSize = 13.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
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
                }
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("全部", "流程", "脚本", "定时").forEachIndexed { idx, label ->
                        val active = filterMode == idx
                        Box(
                            Modifier.heightIn(min = 32.dp)
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (active) Color(AppPalette.INVERSE_SURFACE)
                                    else MaterialTheme.colorScheme.surface
                                )
                                .border(
                                    1.dp,
                                    if (active) Color(AppPalette.INVERSE_SURFACE)
                                    else MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(50)
                                )
                                .clickable { filterMode = idx }
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                label,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (active) Color.White else Color(AppPalette.ON_SURFACE_VARIANT)
                            )
                        }
                    }
                }
            }
        }

        if (tasks.isEmpty()) {
            item(key = "__empty__") {
                EmptyState(
                    "还没有任务",
                    "点击右下角「新建任务」快速开始，或到「资源库」导入脚本与备份。",
                    R.drawable.ic_nav_tasks
                )
            }
        } else if (displayedNames.isEmpty()) {
            item(key = "__filtered_empty__") {
                EmptyState(
                    "没有匹配的任务",
                    "试试清空关键词或切换筛选胶囊。",
                    R.drawable.ic_search,
                    "重置筛选"
                ) {
                    searchQuery = ""
                    filterMode = 0
                }
            }
        } else {
            itemsIndexed(displayedNames, key = { _, name -> name }) { _, name ->
                val task = tasksByName[name] ?: return@itemsIndexed
                val isVisual = visualMap[name] == true
                var iconTop by remember { mutableFloatStateOf(0f) }
                // 筛选或搜索状态下禁止拖动排序，避免用子集顺序覆盖完整 TaskOrder。
                val dragEnabled = !taskMutationBusy && !taskTransferBusy && !isFiltering
                val isDragging = dragging == name

                SwipeDeleteTask(
                    taskName = name,
                    enabled = !taskMutationBusy && !taskTransferBusy && dragging == null &&
                        !runState.running && !RecordingService.active && deletingTask == null,
                    modifier = Modifier
                        .then(if (isDragging) Modifier else Modifier.animateItem())
                        .clip(RoundedCornerShape(16.dp)),
                    onDelete = { deletingTask = name }
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = if (isDragging) MaterialTheme.colorScheme.secondaryContainer
                        else MaterialTheme.colorScheme.surface,
                        shadowElevation = if (isDragging) 8.dp else 1.dp,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isDragging) Color(AppPalette.SUCCESS).copy(alpha = 0.5f)
                            else MaterialTheme.colorScheme.outlineVariant
                        )
                    ) {
                        TaskRow(
                            task = task,
                            isVisual = isVisual,
                            runState = runState,
                            iconDragModifier = Modifier
                                .semantics { contentDescription = "长按「$name」的图标拖动排序" }
                                .onGloballyPositioned { iconTop = it.positionInRoot().y }
                                .pointerInput(name, dragEnabled) {
                                    if (dragEnabled) detectDragGesturesAfterLongPress(
                                        onDragStart = { offset ->
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            dragRevision = taskOrderRevision
                                            orderDraft = latestTasks.map { it.name }
                                            dragging = name
                                            pointerY = iconTop - listTop + offset.y
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            pointerY += amount.y
                                            reorderAtPointer()
                                        },
                                        onDragEnd = {
                                            val result = orderDraft
                                            val revision = dragRevision
                                            val before = latestTasks.map { it.name }
                                            dragging = null
                                            if (result != null && result != before) {
                                                scope.launch {
                                                    val failure = withContext(Dispatchers.IO) {
                                                        runCatching { TaskOrder.save(this@TaskListSection, revision, result) }
                                                            .exceptionOrNull()
                                                    }
                                                    tasks = withContext(Dispatchers.IO) { TaskManager.listTasks(this@TaskListSection) }
                                                    taskOrderRevision = withContext(Dispatchers.IO) { TaskOrder.read(this@TaskListSection).revision }
                                                    orderDraft = null
                                                    Toast.makeText(
                                                        this@TaskListSection,
                                                        failure?.message ?: "任务顺序已保存",
                                                        if (failure == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
                                                    ).show()
                                                }
                                            } else orderDraft = null
                                        },
                                        onDragCancel = { dragging = null; orderDraft = null }
                                    )
                                }
                        )
                    }
                }
            }
            item(key = "__hint__") {
                Text(
                    if (isFiltering) "筛选中暂不可拖动排序 · 清空条件后可长按图标排序"
                    else "长按图标拖动排序 · 左滑任务删除 · 点右侧芯片直达编辑",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 2.dp)
                )
            }
        }
    }
}

/** 独立轻浮任务卡：语义图标（长按排序）+ 名称/状态副标 + 右侧「编排/代码」直达芯片。 */
@Composable
private fun MainActivity.TaskRow(
    task: TaskManager.TaskInfo,
    isVisual: Boolean,
    runState: ScriptRunner.RunState,
    iconDragModifier: Modifier = Modifier
) {
    val schedule = schedules[task.name]
    val enabled = !taskMutationBusy && !taskTransferBusy
    val isCurrentRunning = runState.running && runState.taskName == task.name
    val subtitle = buildList {
        if (schedule != null) add(schedule.describe())
        else add(if (isVisual) "可视化流程" else "脚本任务")
        val extra = taskSubtitles[task.name].orEmpty()
        if (extra.isNotBlank()) add(extra)
    }.joinToString(" · ")

    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled) { menuTask = task.name }
            .heightIn(min = 66.dp)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(40.dp).then(iconDragModifier), contentAlignment = Alignment.Center) {
            IconTile(
                icon = when {
                    schedule != null -> R.drawable.ic_clock
                    isVisual -> R.drawable.ic_flow
                    task.name.contains("图") || task.name.contains("截") -> R.drawable.ic_tool_shot
                    task.name.contains("阅读") || task.name.contains("日志") -> R.drawable.ic_tool_log
                    task.name.contains("签到") || task.name.contains("领取") -> R.drawable.ic_check
                    else -> R.drawable.ic_code
                },
                warm = schedule != null,
                blue = schedule == null && !isVisual
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                task.name,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .45f)
            )
            Text(
                subtitle,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        if (isCurrentRunning) {
            StatusBadge(if (runState.paused) "已暂停" else "运行中", warning = runState.paused)
        } else {
            val chipBg = if (isVisual) AppPalette.PRIMARY_CONTAINER else AppPalette.BLUE_CONTAINER
            val chipFg = if (isVisual) AppPalette.ON_PRIMARY_CONTAINER else AppPalette.BLUE
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(chipBg),
                contentColor = Color(chipFg)
            ) {
                Box(
                    Modifier.heightIn(min = 32.dp)
                        .clickable(enabled = enabled && !runState.running) {
                            if (isVisual) editFlow(task.name) else editTask(task.name)
                        }
                        .padding(horizontal = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (isVisual) "编排" else "代码",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
