package com.forest.android.assistant.ui.main

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forest.android.assistant.MainActivity
import com.forest.android.assistant.R
import com.forest.android.assistant.core.floaty.FloatyManager
import com.forest.android.assistant.openCaptureDialog
import com.forest.android.assistant.ui.*
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape

/** 运行准备页：无障碍、悬浮窗与截屏能力状态。 */

@Composable
internal fun MainActivity.PermissionsContent(onOpenSettings: () -> Unit = { mainTab = 3 }) {
    val readyCount = listOf(a11yEnabled, overlayGranted, captureReady).count { it }
    val allReady = readyCount == 3
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 深色就绪概览，右侧圆环显示已开启数量。
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color(AppPalette.INVERSE_SURFACE))
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "READY WHEN YOU ARE",
                    color = Color(AppPalette.INVERSE_SUBTLE),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    letterSpacing = 1.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    if (allReady) "一切就绪，放心开始" else "再一步，就准备好了",
                    color = Color.White,
                    fontSize = 19.sp,
                    lineHeight = 25.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                )
                Text(
                    "按任务所需，开启对应能力。",
                    color = Color(AppPalette.INVERSE_ON_SURFACE),
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }
            Box(
                Modifier.size(54.dp)
                    .border(
                        3.dp,
                        if (allReady) Color(0xFF88C0A8) else Color(AppPalette.INVERSE_ACCENT),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "$readyCount/3",
                    color = if (allReady) Color(0xFFC7DFD2) else Color(AppPalette.INVERSE_ACCENT),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        PermissionStatusRow(
            title = "无障碍服务",
            desc = "用于点击、滑动、手势和录制操作。",
            icon = R.drawable.ic_permission_gesture,
            granted = a11yEnabled,
            action = if (a11yEnabled) "管理" else "去开启"
        ) {
            if (a11yEnabled) keepAliveDialog = true
            else startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        PermissionStatusRow(
            title = "悬浮窗权限",
            desc = "让任务面板和快捷工具出现在其他应用上。",
            icon = R.drawable.ic_floaty,
            granted = overlayGranted,
            action = if (overlayGranted) "管理" else "去开启"
        ) {
            if (overlayGranted) onOpenSettings() else FloatyManager.requestOverlayPermission(this@PermissionsContent)
        }
        PermissionStatusRow(
            title = "截屏能力",
            desc = "用于找图、找色、OCR 和截图。",
            icon = R.drawable.ic_tool_shot,
            granted = captureReady,
            action = "设置"
        ) { openCaptureDialog() }

        InfoNotice("先开启权限，再执行依赖该能力的任务；截屏方式需要手动确认并测试。", compact = true)
        TextButton(onClick = { keepAliveDialog = true }) {
            Text("服务容易中断？查看保活指引", fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun MainActivity.PermissionStatusRow(
    title: String,
    desc: String,
    icon: Int,
    granted: Boolean,
    action: String,
    onClick: () -> Unit
) {
    Surface(
        Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconTile(icon, success = granted, warm = !granted)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    title,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    desc,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = Color(if (granted) AppPalette.SECONDARY_CONTAINER else AppPalette.PRIMARY),
                contentColor = Color(if (granted) AppPalette.SUCCESS else AppPalette.ON_PRIMARY)
            ) {
                Box(
                    Modifier.heightIn(min = 34.dp)
                        .clickable(onClick = onClick)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (granted) "已开启 · $action" else action,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

/** 独立权限页兼容包装。 */
@Composable
internal fun MainActivity.PermissionsTab() {
    Column(Modifier.fillMaxSize()) {
        PageHeading("运行准备", "能力按需开启，状态一目了然", compact = true)
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            PermissionsContent()
        }
    }
}
