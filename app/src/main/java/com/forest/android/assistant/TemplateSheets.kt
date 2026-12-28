package com.forest.android.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forest.android.assistant.ui.AppRoundedCornerShape as RoundedCornerShape
import com.forest.android.assistant.ui.AppSheetDragHandle
import com.forest.android.assistant.ui.DesignField
import com.forest.android.assistant.ui.InfoNotice
import com.forest.android.assistant.ui.PrimaryAction
import com.forest.android.assistant.ui.SecondaryAction

/** 新建/编辑模板或保存步骤为模板时共用的名称与说明表单。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TemplateInfoSheet(
    title: String,
    subtitle: String,
    initialName: String,
    initialDescription: String,
    confirmLabel: String,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var description by remember(initialDescription) { mutableStateOf(initialDescription) }
    val trimmed = name.trim()
    val nameInvalid = trimmed.isEmpty() || trimmed.length > 50 || trimmed.any(Char::isISOControl)
    val nameError = when {
        name.isEmpty() -> null
        trimmed.isEmpty() -> "请输入模板名称"
        trimmed.length > 50 || trimmed.any(Char::isISOControl) -> "模板名称需为 1～50 个字符"
        else -> null
    }
    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = { AppSheetDragHandle() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)) {
            Text(title, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotBlank()) Text(subtitle, fontSize = 11.sp, lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 12.dp))
            DesignField(
                "模板名称", name,
                { value -> if (value.length <= 50) name = value },
                "1～50 个字符", error = nameError, compact = true
            )
            Spacer(Modifier.height(8.dp))
            DesignField(
                "说明（选填）", description,
                { value -> if (value.length <= 1000) description = value },
                "描述这个模板的用途，最多 1000 个字符", compact = true
            )
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                InfoNotice(error, error = true, compact = true)
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) { SecondaryAction("取消", !busy) { onDismiss() } }
                Box(Modifier.weight(1f)) {
                    PrimaryAction(if (busy) "正在保存…" else confirmLabel, !busy && !nameInvalid) {
                        onConfirm(trimmed, description.trim())
                    }
                }
            }
        }
    }
}
