package com.forest.android.assistant.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.forest.android.assistant.R
import com.forest.android.assistant.core.task.TaskGroup
import com.forest.android.assistant.core.task.TaskGroups
import com.forest.android.assistant.core.task.TaskLoop
import com.forest.android.assistant.core.task.TaskManager
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape
import com.forest.android.assistant.ui.AppToast as Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** APP、Web 和悬浮窗共用 TaskGroups；每次修改携带 revision，避免覆盖其他端的新数据。 */
@Composable
fun TaskGroupsPage(
    lifecycle: Lifecycle,
    modifier: Modifier = Modifier,
    onSwitchToTasks: () -> Unit,
    createSignal: Int = 0,
    onOpenTask: (String) -> Unit = {},
    headerCard: @Composable () -> Unit = { TaskWorkspaceHero() }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var groups by remember { mutableStateOf(emptyList<TaskGroup>()) }
    var taskNames by remember { mutableStateOf(emptyList<String>()) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var nameDialog by remember { mutableStateOf(false) }
    var nameTarget by remember { mutableStateOf<TaskGroup?>(null) }
    var membersTarget by remember { mutableStateOf<TaskGroup?>(null) }
    var deleteTarget by remember { mutableStateOf<TaskGroup?>(null) }
    var actionsExpanded by remember(selectedId) { mutableStateOf(false) }

    suspend fun refresh() {
        val snapshot = withContext(Dispatchers.IO) {
            synchronized(TaskManager) {
                TaskGroups.list(context) to TaskManager.listTasks(context).map { it.name }
            }
        }
        groups = snapshot.first
        taskNames = snapshot.second
        loaded = true
        error = null
        if (selectedId != null && groups.none { it.id == selectedId }) selectedId = null
    }

    fun mutate(message: String, action: () -> String?) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                val nextId = withContext(Dispatchers.IO + NonCancellable) { action() }
                nameDialog = false
                membersTarget = null
                deleteTarget = null
                selectedId = nextId
                refresh()
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                error = failure.message ?: "分组操作失败"
                Toast.makeText(context, error, Toast.LENGTH_LONG).show()
                val messageText = error
                runCatching { refresh() }
                error = messageText
                nameDialog = false
                membersTarget = null
                deleteTarget = null
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(createSignal) {
        if (createSignal > 0) {
            nameTarget = null
            nameDialog = true
        }
    }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                if (!busy) try {
                    refresh()
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    error = failure.message ?: "读取分组失败"
                }
                delay(1000)
            }
        }
    }
    val selected = groups.find { it.id == selectedId }
    BackHandler(selected != null && !busy) { selectedId = null }

    Column(modifier.fillMaxWidth()) {
        if (selected == null) {
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 92.dp)
            ) {
                item(key = "__hero__") { headerCard() }
                item(key = "__tabs__") {
                    SegmentedTabs(
                        options = listOf("全部任务 ${taskNames.size}", "任务分组"),
                        selectedIndex = 1,
                        modifier = Modifier.fillMaxWidth()
                    ) { if (it == 0) onSwitchToTasks() }
                }
                error?.let { message ->
                    item(key = "__error__") {
                        InfoNotice(message, error = true)
                    }
                }
                if (busy) item(key = "__busy__") { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (!loaded && error == null) {
                    item(key = "__loading__") {
                        Text("正在读取分组…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (loaded && groups.isEmpty()) {
                    item(key = "__empty__") {
                        EmptyState(
                            "还没有分组",
                            "创建分组后，可添加任务并调整执行顺序。",
                            R.drawable.ic_folder,
                            "新建分组"
                        ) { nameTarget = null; nameDialog = true }
                    }
                }
                itemsIndexed(groups, key = { _, group -> group.id }) { _, group ->
                    Surface(
                        modifier = Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(enabled = !busy) { selectedId = group.id },
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 1.dp,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconTile(R.drawable.ic_folder)
                                Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp)) {
                                    Text(
                                        group.name,
                                        fontSize = 15.sp,
                                        lineHeight = 20.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "${group.taskNames.size} 个任务 · 与 Web 及悬浮窗同步",
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 2.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                CompositionLocalProvider(LocalContentColor provides Color(AppPalette.OUTLINE)) {
                                    AppIcon(R.drawable.ic_arrow, modifier = Modifier.size(16.dp))
                                }
                            }
                            if (group.taskNames.isEmpty()) {
                                Text(
                                    "暂无成员，点击进入添加任务",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    group.taskNames.take(3).forEach { member ->
                                        Text(
                                            member,
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp,
                                            color = Color(AppPalette.ON_SURFACE_VARIANT),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .widthIn(max = 104.dp)
                                                .background(Color(AppPalette.SURFACE_CONTAINER), RoundedCornerShape(8.dp))
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                    if (group.taskNames.size > 3) {
                                        Text(
                                            "+${group.taskNames.size - 3}",
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(AppPalette.PRIMARY),
                                            modifier = Modifier
                                                .background(Color(AppPalette.PRIMARY_CONTAINER), RoundedCornerShape(8.dp))
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (groups.isNotEmpty()) {
                    item(key = "__hint__") {
                        Text(
                            "同一任务可加入多个分组，成员与顺序实时同步到 Web 和悬浮窗。",
                            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            DetailPage(
                title = "分组详情",
                subtitle = "${selected.name} · ${selected.taskNames.size} 个任务",
                onBack = { if (!busy) selectedId = null },
                scrollable = false,
                actions = {
                    IconButton(enabled = !busy, onClick = { membersTarget = selected }) {
                        AppIcon(R.drawable.ic_add, "添加任务")
                    }
                    IconButton(enabled = !busy, onClick = { actionsExpanded = true }) {
                        AppIcon(R.drawable.ic_more, "分组操作")
                    }
                }
            ) {
                SectionCard {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconTile(R.drawable.ic_folder)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(selected.name, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "${selected.taskNames.size} 个任务 · 长按图标排序 · 左滑移出",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                }
                error?.let { InfoNotice(it, error = true) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                GroupMembersList(
                    group = selected,
                    busy = busy,
                    modifier = Modifier.weight(1f),
                    onAdd = { if (!busy) membersTarget = selected },
                    onOpenTask = onOpenTask
                ) { original, members ->
                    mutate("分组已保存") {
                        TaskGroups.update(context, original.id, original.revision, original.name, members).id
                    }
                }
            }
        }
    }

    if (actionsExpanded && selected != null) {
        ActionSheet("分组操作", onDismiss = { actionsExpanded = false }) {
            SectionCard {
                DesignRow("重命名分组", "修改分组名称", R.drawable.ic_edit, enabled = !busy, compact = true) {
                    actionsExpanded = false; nameTarget = selected; nameDialog = true
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DesignRow("删除分组", "任务本身会保留", R.drawable.ic_clear_tasks, enabled = !busy, compact = true, danger = true) {
                    actionsExpanded = false; deleteTarget = selected
                }
            }
        }
    }
    if (nameDialog) {
        val target = nameTarget
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        val trimmed = name.trim()
        val invalid = trimmed.isBlank() || trimmed.length > 50 || trimmed.any(Char::isISOControl) ||
            groups.any { it.id != target?.id && it.name == trimmed }
        FormBottomSheet(
            title = if (target == null) "新建分组" else "重命名分组",
            subtitle = "把有关的任务放在一起",
            onDismiss = { if (!busy) nameDialog = false },
            busy = busy,
            footer = {
                PrimaryAction(
                    if (busy) "正在保存…" else if (target == null) "创建分组" else "保存分组",
                    !busy && !invalid
                ) {
                    mutate(if (target == null) "分组已创建" else "分组已重命名") {
                        if (target == null) TaskGroups.create(context, name, emptyList()).id
                        else TaskGroups.update(context, target.id, target.revision, name, target.taskNames).id
                    }
                }
            }
        ) {
            DesignField(
                label = "分组名称",
                value = name,
                onValueChange = { name = it },
                hint = "例如：早晨例行、晚间整理。最多 50 个字符。",
                error = if (trimmed.isNotEmpty() && invalid) "名称非法或与现有分组重复" else null,
                compact = true
            )
            InfoNotice(
                if (target == null) "先给分组起个名字，再添加需要依次执行的任务。" else "组内任务与执行顺序会一同保留。",
                compact = true
            )
        }
    }
    membersTarget?.let { target ->
        val available = taskNames.filterNot { it in target.taskNames }
        GroupTaskPicker(target, available, busy, onDismiss = { if (!busy) membersTarget = null }, onConfirm = { picked ->
            mutate("任务已加入分组") {
                TaskGroups.update(context, target.id, target.revision, target.name, target.taskNames + picked).id
            }
        })
    }
    deleteTarget?.let { target ->
        ConfirmActionSheet(
            title = "删除分组",
            message = "确定删除「${target.name}」？分组及组内顺序会删除，任务本身会保留。此操作无法撤销。",
            confirmLabel = if (busy) "正在删除…" else "删除分组",
            onDismiss = { if (!busy) deleteTarget = null },
            onConfirm = { mutate("分组已删除") { TaskGroups.delete(context, target.id, target.revision); null } },
            danger = true,
            busy = busy
        )
    }
}

@Composable
private fun GroupTaskPicker(
    group: TaskGroup,
    available: List<String>,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit
) {
    val context = LocalContext.current
    var picked by rememberSaveable(group.id) { mutableStateOf(emptyList<String>()) }
    var descriptions by remember { mutableStateOf(emptyMap<String, String>()) }
    LaunchedEffect(available) {
        descriptions = withContext(Dispatchers.IO) {
            available.associateWith { name ->
                val config = TaskManager.readConfig(context, name)
                config.desc.ifBlank { config.target?.let { "目标：$it" } ?: "" }
            }
        }
    }
    val selected = available.filter { it in picked }
    DetailPage(
        "添加任务",
        group.name,
        { if (!busy) onDismiss() },
        actions = {
            if (available.isNotEmpty()) TextButton(enabled = !busy, onClick = {
                picked = if (selected.size == available.size) emptyList() else available
            }) { Text(if (selected.size == available.size) "取消全选" else "全选") }
        },
        footer = {
            Column(Modifier.widthIn(max = 804.dp).fillMaxWidth().align(Alignment.CenterHorizontally)) {
                if (available.isNotEmpty()) PrimaryAction(
                    if (busy) "正在添加…" else if (selected.isEmpty()) "添加所选任务" else "添加所选任务（${selected.size}）",
                    enabled = !busy && selected.isNotEmpty()
                ) { onConfirm(selected) }
                else PrimaryAction("返回分组", enabled = !busy, onClick = onDismiss)
            }
        }
    ) {
        if (available.isEmpty()) {
            EmptyState("所有任务都已在分组中", "你可以返回查看执行顺序。", R.drawable.ic_check)
        } else {
            SectionLabel("选择任务")
            WorkCard(Modifier.fillMaxWidth()) {
                available.forEachIndexed { index, name ->
                    val checked = name in picked
                    DesignRow(
                        name,
                        descriptions[name].orEmpty(),
                        R.drawable.ic_code,
                        enabled = !busy,
                        trailing = { Checkbox(checked, enabled = !busy, onCheckedChange = null) }
                    ) {
                        picked = if (checked) picked - name else picked + name
                    }
                    if (index < available.lastIndex) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

/** 拖动期间仅调整预览，松手后一次保存；取消手势恢复原顺序。 */
@Composable
private fun GroupMembersList(
    group: TaskGroup,
    busy: Boolean,
    modifier: Modifier,
    onAdd: () -> Unit,
    onOpenTask: (String) -> Unit,
    onSave: (TaskGroup, List<String>) -> Unit
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()
    var subtitles by remember(group.id) { mutableStateOf(emptyMap<String, String>()) }
    var draft by remember(group.id) { mutableStateOf<List<String>?>(null) }
    var dragging by remember(group.id) { mutableStateOf<String?>(null) }
    var dragGroup by remember(group.id) { mutableStateOf<TaskGroup?>(null) }
    var pointerY by remember { mutableFloatStateOf(0f) }
    var listTop by remember { mutableFloatStateOf(0f) }
    val names = draft ?: group.taskNames
    val latestNames by rememberUpdatedState(names)
    val latestSave by rememberUpdatedState(onSave)
    val latestGroup by rememberUpdatedState(group)
    LaunchedEffect(group.taskNames) {
        subtitles = withContext(Dispatchers.IO) {
            group.taskNames.associateWith { name ->
                val config = TaskManager.readConfig(context, name)
                val base = config.desc.ifBlank { config.target?.let { "目标：$it" } ?: "" }
                val repeated = if (config.loop.mode != TaskLoop.Mode.COUNT || config.loop.count > 1)
                    config.loop.describe() else ""
                listOf(base, repeated).filter(String::isNotBlank).joinToString(" · ")
                    .ifBlank { "脚本任务 · 待运行" }
            }
        }
    }
    fun reorderAtPointer() {
        val name = dragging ?: return
        val from = latestNames.indexOf(name)
        val hit = listState.layoutInfo.visibleItemsInfo.firstOrNull { pointerY >= it.offset && pointerY < it.offset + it.size } ?: return
        val to = latestNames.indexOf(hit.key as? String)
        if (from >= 0 && to >= 0 && from != to) draft = latestNames.toMutableList().apply { add(to, removeAt(from)) }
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
            if (delta != 0f) { listState.scrollBy(delta); reorderAtPointer() }
            delay(16)
        }
    }
    LaunchedEffect(group.revision, busy) { if (dragging == null) draft = null }
    LazyColumn(
        modifier.fillMaxWidth().onGloballyPositioned { listTop = it.positionInRoot().y },
        state = listState,
        contentPadding = PaddingValues(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (names.isEmpty()) item(key = "__empty__") {
            EmptyState("分组暂无任务", "添加已有任务，按你设置的顺序执行。", R.drawable.ic_nav_tasks, "添加任务", onAdd)
        }
        itemsIndexed(names, key = { _, name -> name }) { _, name ->
            var handleTop by remember { mutableFloatStateOf(0f) }
            val isDragging = dragging == name
            SwipeRemoveMember(
                enabled = !busy && dragging == null,
                modifier = Modifier.clip(RoundedCornerShape(14.dp)),
                onRemove = { latestSave(latestGroup, latestNames - name) }
            ) {
                Surface(
                    Modifier.fillMaxWidth(),
                    color = if (isDragging) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                    shadowElevation = if (isDragging) 6.dp else 1.dp,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = 62.dp)
                            .padding(horizontal = 13.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(40.dp)
                                .semantics { contentDescription = "长按「$name」的图标拖动排序" }
                                .onGloballyPositioned { handleTop = it.positionInRoot().y }
                                .pointerInput(name, busy) {
                                    if (!busy) detectDragGesturesAfterLongPress(
                                        onDragStart = { offset ->
                                            dragGroup = latestGroup
                                            draft = latestGroup.taskNames
                                            dragging = name
                                            pointerY = handleTop - listTop + offset.y
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            pointerY += amount.y
                                            reorderAtPointer()
                                        },
                                        onDragEnd = {
                                            val result = draft
                                            val original = dragGroup
                                            dragging = null
                                            if (result != null && original != null && result != original.taskNames) {
                                                latestSave(original, result)
                                            } else draft = null
                                        },
                                        onDragCancel = { dragging = null; draft = null }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            IconTile(R.drawable.ic_code, blue = true)
                        }
                        Column(
                            Modifier.weight(1f)
                                .clickable(enabled = !busy) { onOpenTask(name) }
                                .padding(horizontal = 12.dp)
                        ) {
                            Text(
                                name,
                                fontSize = 14.sp,
                                lineHeight = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                subtitles[name] ?: "脚本任务 · 待运行",
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        CompositionLocalProvider(LocalContentColor provides Color(AppPalette.OUTLINE)) {
                            AppIcon(R.drawable.ic_arrow, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeRemoveMember(
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onRemove: () -> Unit,
    content: @Composable () -> Unit
) {
    val scope = rememberCoroutineScope()
    val threshold = with(LocalDensity.current) { 96.dp.toPx() }
    val state = rememberSwipeToDismissBoxState(positionalThreshold = { width -> minOf(width * .35f, threshold) })
    SwipeToDismissBox(
        state = state,
        modifier = modifier.fillMaxWidth().semantics {
            customActions = listOf(CustomAccessibilityAction("移出分组") {
                if (enabled) onRemove()
                enabled
            })
        },
        enableDismissFromStartToEnd = false,
        gesturesEnabled = enabled,
        onDismiss = { direction ->
            if (direction == SwipeToDismissBoxValue.EndToStart && enabled) onRemove()
            scope.launch { state.reset() }
        },
        backgroundContent = {
            SwipeDestructiveAction("移出分组", R.drawable.ic_clear_tasks)
        }
    ) { content() }
}
