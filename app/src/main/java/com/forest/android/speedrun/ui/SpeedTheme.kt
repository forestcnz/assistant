package com.forest.android.speedrun.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 雕雕快跑共享色板（沿用原「雾蓝暖白」方案）。 */
private object SpeedPalette {
    const val PRIMARY = 0xFF3566A0.toInt()
    const val ON_PRIMARY = 0xFFFFFFFF.toInt()
    const val PRIMARY_CONTAINER = 0xFFEDF2F8.toInt()
    const val ON_PRIMARY_CONTAINER = 0xFF284F7D.toInt()
    const val SECONDARY_CONTAINER = 0xFFEDF5F1.toInt()
    const val TERTIARY = 0xFF94601F.toInt()
    const val TERTIARY_CONTAINER = 0xFFFBF2DF.toInt()
    const val BACKGROUND = 0xFFFAF9F6.toInt()
    const val SURFACE = 0xFFFFFFFF.toInt()
    const val SURFACE_CONTAINER_LOW = 0xFFF7F8FA.toInt()
    const val SURFACE_CONTAINER = 0xFFEEF1F5.toInt()
    const val ON_SURFACE = 0xFF223047.toInt()
    const val ON_SURFACE_VARIANT = 0xFF616E80.toInt()
    const val OUTLINE = 0xFFA7B1BE.toInt()
    const val OUTLINE_VARIANT = 0xFFE2E5EA.toInt()
    const val SUCCESS = 0xFF36735B.toInt()
    const val ERROR = 0xFFAE4647.toInt()
    const val ON_ERROR = 0xFFFFFFFF.toInt()
    const val ERROR_CONTAINER = 0xFFF9E9E6.toInt()
    const val INVERSE_SURFACE = 0xFF223047.toInt()
    const val INVERSE_ON_SURFACE = 0xFFD1DEEE.toInt()
    const val INVERSE_ACCENT = 0xFFEBD9B4.toInt()
}

private val SpeedColors = lightColorScheme(
    primary = Color(SpeedPalette.PRIMARY),
    onPrimary = Color(SpeedPalette.ON_PRIMARY),
    primaryContainer = Color(SpeedPalette.PRIMARY_CONTAINER),
    onPrimaryContainer = Color(SpeedPalette.ON_PRIMARY_CONTAINER),
    secondary = Color(SpeedPalette.SUCCESS),
    onSecondary = Color.White,
    secondaryContainer = Color(SpeedPalette.SECONDARY_CONTAINER),
    onSecondaryContainer = Color(SpeedPalette.SUCCESS),
    tertiary = Color(SpeedPalette.TERTIARY),
    onTertiary = Color.White,
    tertiaryContainer = Color(SpeedPalette.TERTIARY_CONTAINER),
    onTertiaryContainer = Color(SpeedPalette.TERTIARY),
    background = Color(SpeedPalette.BACKGROUND),
    onBackground = Color(SpeedPalette.ON_SURFACE),
    surface = Color(SpeedPalette.SURFACE),
    surfaceTint = Color(SpeedPalette.PRIMARY),
    surfaceDim = Color(0xFFDCE1DA),
    surfaceBright = Color.White,
    surfaceContainerLowest = Color(SpeedPalette.SURFACE),
    surfaceContainerLow = Color(SpeedPalette.SURFACE_CONTAINER_LOW),
    surfaceContainer = Color(SpeedPalette.SURFACE_CONTAINER),
    surfaceContainerHigh = Color(0xFFE6EAE3),
    surfaceContainerHighest = Color(0xFFDDE3DB),
    onSurface = Color(SpeedPalette.ON_SURFACE),
    surfaceVariant = Color(SpeedPalette.SECONDARY_CONTAINER),
    onSurfaceVariant = Color(SpeedPalette.ON_SURFACE_VARIANT),
    inverseSurface = Color(SpeedPalette.INVERSE_SURFACE),
    inverseOnSurface = Color(SpeedPalette.INVERSE_ON_SURFACE),
    inversePrimary = Color(SpeedPalette.INVERSE_ACCENT),
    outline = Color(SpeedPalette.OUTLINE),
    outlineVariant = Color(SpeedPalette.OUTLINE_VARIANT),
    error = Color(SpeedPalette.ERROR),
    onError = Color(SpeedPalette.ON_ERROR),
    errorContainer = Color(SpeedPalette.ERROR_CONTAINER),
    onErrorContainer = Color(0xFF842C32)
)

/** 所有原生页面共用配色、文字层级与圆角；不依赖动态壁纸色。 */
@Composable
fun SpeedTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SpeedColors,
        typography = Typography(
            headlineLarge = TextStyle(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
            headlineSmall = TextStyle(fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
            titleLarge = TextStyle(fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
            titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
            titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
            bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 23.sp),
            bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 22.sp),
            bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 18.sp),
            labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
            labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium)
        ),
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp),
            small = RoundedCornerShape(12.dp),
            medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(18.dp),
            extraLarge = RoundedCornerShape(24.dp)
        ),
        content = content
    )
}

@Composable
fun AppIcon(@DrawableRes resource: Int, description: String? = null, modifier: Modifier = Modifier.size(22.dp)) {
    // 调用方可为装饰图标和紧凑按钮指定尺寸，默认仍为 22dp。
    Icon(painterResource(resource), contentDescription = description, modifier = modifier)
}

@Composable
fun WorkCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        content = content
    )
}

@Composable
fun PrimaryAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 48.dp),
        shape = RoundedCornerShape(11.dp)
    ) { Text(label) }
}

@Composable
fun SectionLabel(title: String) {
    Text(
        title,
        modifier = Modifier.padding(start = 3.dp, top = 8.dp),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}
