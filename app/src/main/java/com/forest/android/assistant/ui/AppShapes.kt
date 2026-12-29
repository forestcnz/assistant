package com.forest.android.assistant.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// 统一使用设计稿标准圆角（10/16/20/24dp），取消原有的 0.65f 全局压缩系数，
// 让卡片、抽屉与 RoundedCornerShape(50) 胶囊恢复清晰的层级与呼吸感。
internal fun AppRoundedCornerShape(size: Dp): RoundedCornerShape =
    RoundedCornerShape(size)

internal fun AppRoundedCornerShape(percent: Int): RoundedCornerShape =
    RoundedCornerShape(percent)

internal fun AppRoundedCornerShape(
    topStart: Dp = 0.dp,
    topEnd: Dp = 0.dp,
    bottomEnd: Dp = 0.dp,
    bottomStart: Dp = 0.dp
): RoundedCornerShape = RoundedCornerShape(
    topStart = topStart,
    topEnd = topEnd,
    bottomEnd = bottomEnd,
    bottomStart = bottomStart
)
