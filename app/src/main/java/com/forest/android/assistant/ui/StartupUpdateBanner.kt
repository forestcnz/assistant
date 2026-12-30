package com.forest.android.assistant.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.forest.android.assistant.R
import com.forest.android.assistant.core.update.UpdateManifest
import kotlinx.coroutines.delay

/** APP 启动检查发现新版本时，在顶部短暂提示 3 秒，点击可打开应用更新页。 */
@Composable
internal fun StartupUpdateBanner(
    update: UpdateManifest?,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var shown by remember { mutableStateOf<UpdateManifest?>(null) }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(update) {
        if (update != null) {
            shown = update
            visible = true
            delay(3_000)
            visible = false
            onDismiss()
        } else {
            visible = false
        }
    }
    val banner = shown
    AnimatedVisibility(
        visible = visible && banner != null,
        enter = slideInVertically { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (banner != null) {
            Surface(
                shape = AppRoundedCornerShape(16.dp),
                color = Color(AppPalette.INVERSE_SURFACE),
                contentColor = Color.White,
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth().clickable {
                    visible = false
                    onDismiss()
                    onOpen()
                },
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = Color(AppPalette.INVERSE_ACCENT).copy(alpha = 0.18f),
                        contentColor = Color(AppPalette.INVERSE_ACCENT),
                        shape = AppRoundedCornerShape(10.dp)
                    ) {
                        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                            AppIcon(R.drawable.ic_import, modifier = Modifier.size(19.dp))
                        }
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text("发现新版本 ${banner.versionName}", fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "点击查看更新说明并下载",
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = Color(AppPalette.INVERSE_SUBTLE),
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    AppIcon(R.drawable.ic_arrow, modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}
