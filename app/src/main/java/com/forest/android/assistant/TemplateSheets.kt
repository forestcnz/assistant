package com.forest.android.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.forest.android.assistant.ui.DesignField
import com.forest.android.assistant.ui.FormBottomSheet
import com.forest.android.assistant.ui.InfoNotice
import com.forest.android.assistant.ui.PrimaryAction
import com.forest.android.assistant.ui.SecondaryAction

/** 新建/编辑模板或保存步骤为模板时共用的名称与说明表单。 */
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
    FormBottomSheet(
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
        busy = busy,
        footer = {
            Row(
                Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(Modifier.weight(1f)) { SecondaryAction("取消", !busy) { onDismiss() } }
                Box(Modifier.weight(1f)) {
                    PrimaryAction(if (busy) "正在保存…" else confirmLabel, !busy && !nameInvalid) {
                        onConfirm(trimmed, description.trim())
                    }
                }
            }
        }
    ) {
        DesignField(
            label = "模板名称",
            value = name,
            onValueChange = { value -> if (value.length <= 50) name = value },
            hint = "1～50 个字符",
            error = nameError,
            compact = true
        )
        DesignField(
            label = "说明（选填）",
            value = description,
            onValueChange = { value -> if (value.length <= 1000) description = value },
            hint = "描述这个模板的用途，最多 1000 个字符",
            compact = true,
            singleLine = false,
            maxLines = 3
        )
        if (error != null) {
            InfoNotice(error, error = true, compact = true)
        }
    }
}
