package com.forest.android.assistant

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import com.forest.android.assistant.ui.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.forest.android.assistant.core.image.AssetCropper
import com.forest.android.assistant.core.image.CropImageFit
import com.forest.android.assistant.core.image.CropRegion
import com.forest.android.assistant.ui.AppIcon
import com.forest.android.assistant.ui.AppPalette
import com.forest.android.assistant.ui.ScriptTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** 只编辑任务已有图片，不依赖截屏授权。 */
class AssetCropActivity : ComponentActivity() {
    private lateinit var model: AssetCropModel
    private val taskName get() = intent.getStringExtra(EXTRA_TASK).orEmpty()
    private val imageName get() = intent.getStringExtra(EXTRA_IMAGE).orEmpty()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model = ViewModelProvider(this)[AssetCropModel::class.java]
        if (model.preview == null) {
            savedInstanceState?.getIntArray("crop_region")?.takeIf { it.size == 4 }?.let {
                model.region = CropRegion(it[0], it[1], it[2], it[3])
            }
        }
        model.load(taskName, imageName)
        setContent {
            ScriptTheme {
                BackHandler(enabled = model.saving) { }
                LaunchedEffect(model.savedFile) {
                    model.savedFile?.let { file ->
                        setResult(RESULT_OK, Intent().putExtra(EXTRA_TASK, taskName).putExtra(EXTRA_IMAGE, file.name))
                        finish()
                    }
                }
                CropScreen()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        model.region?.let { outState.putIntArray("crop_region", intArrayOf(it.left, it.top, it.right, it.bottom)) }
        super.onSaveInstanceState(outState)
    }

    @Composable
    private fun CropScreen() {
        var exactDialog by rememberSaveable { mutableStateOf(false) }
        val preview = model.preview
        val region = model.region
        val valid = preview != null && region?.isValid(preview.width, preview.height) == true
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                AppTopBar(
                    title = "裁剪图片",
                    subtitle = imageName,
                    onBack = { finish() },
                    backEnabled = !model.saving,
                    actions = {
                        CompactActionPill(
                            label = "重选",
                            enabled = preview != null && !model.saving,
                            tone = PillTone.NEUTRAL,
                            onClick = { model.region = null }
                        )
                    }
                )
            },
            bottomBar = {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.navigationBarsPadding()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Box(Modifier.padding(horizontal = 18.dp)) {
                            PrimaryAction(if (model.saving) "保存中…" else "保存裁剪", enabled = valid && !model.saving) {
                                model.save(taskName, imageName, region!!)
                            }
                        }
                    }
                }
            }
        ) { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val imageHeight = (maxHeight * .50f).coerceIn(220.dp, 460.dp)
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        "拖动选区可移动，拖动四角可调整大小。",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        Modifier.fillMaxWidth().height(imageHeight),
                        shape = AppRoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Box(Modifier.fillMaxSize().checkerboardBackground(), contentAlignment = Alignment.Center) {
                            if (preview == null) {
                                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    if (model.error == null) CircularProgressIndicator(color = Color(AppPalette.PRIMARY))
                                    Text(
                                        model.error ?: "正在读取图片…",
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(top = 12.dp)
                                    )
                                    if (model.error != null) {
                                        Box(Modifier.padding(top = 10.dp)) {
                                            CompactActionPill("重试", onClick = { model.load(taskName, imageName) }, tone = PillTone.SOFT)
                                        }
                                    }
                                }
                            } else {
                                CropCanvas(preview, region, !model.saving) { model.region = it }
                                Surface(
                                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                                    shape = AppRoundedCornerShape(50),
                                    color = Color(AppPalette.INVERSE_SURFACE).copy(alpha = 0.80f)
                                ) {
                                    Text(
                                        "原图 ${preview.width} × ${preview.height} px",
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                    if (preview != null) {
                        SectionLabel("当前选区", compact = true, trailing = "单位：原图像素")
                        CropValues(region)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(
                                modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                                shape = AppRoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Box(
                                    Modifier.fillMaxSize().then(
                                        if (!model.saving) Modifier.background(Color.Transparent) else Modifier
                                    ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    TextButton(
                                        enabled = !model.saving,
                                        onClick = { model.region = CropRegion(0, 0, preview.width, preview.height) },
                                        modifier = Modifier.fillMaxSize()
                                    ) {
                                        Text(
                                            "选择整张图片",
                                            fontSize = 13.sp,
                                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                            Surface(
                                modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                                shape = AppRoundedCornerShape(12.dp),
                                color = Color(AppPalette.PRIMARY_CONTAINER)
                            ) {
                                TextButton(
                                    enabled = valid && !model.saving,
                                    onClick = { exactDialog = true },
                                    modifier = Modifier.fillMaxSize()
                                ) {
                                    Text(
                                        "精确调整",
                                        fontSize = 13.sp,
                                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                        color = if (valid && !model.saving) Color(AppPalette.PRIMARY)
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        InfoNotice("保存后替换当前素材，原图移入历史素材；脚本引用保持原路径。", compact = true)
                        model.error?.let { InfoNotice(it, error = true, compact = true) }
                    }
                }
            }
        }
        if (exactDialog && preview != null && region != null) {
            ExactRegionPage(region, preview, onDismiss = { exactDialog = false },
                onApply = { model.region = it; exactDialog = false })
        }
    }

    companion object {
        const val EXTRA_TASK = "task_name"
        const val EXTRA_IMAGE = "image_name"
    }
}

/** 旋转时保留预览、选区和正在执行的保存，避免重复落盘。 */
class AssetCropModel(application: Application) : AndroidViewModel(application) {
    var preview by mutableStateOf<AssetCropper.Preview?>(null)
        private set
    var region by mutableStateOf<CropRegion?>(null)
    var error by mutableStateOf<String?>(null)
    var saving by mutableStateOf(false)
        private set
    var savedFile by mutableStateOf<File?>(null)
        private set
    private var loading = false

    fun load(task: String, image: String) {
        if (loading || preview != null) return
        loading = true
        error = null
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    AssetCropper.load(getApplication(), task, image)
                }
                preview = result
                if (region?.isValid(result.width, result.height) == false) region = null
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                error = failure.message ?: "图片读取失败"
            } catch (_: OutOfMemoryError) {
                error = "图片过大，内存不足"
            } finally {
                loading = false
            }
        }
    }

    fun save(task: String, image: String, region: CropRegion) {
        if (saving || savedFile != null) return
        saving = true
        error = null
        viewModelScope.launch {
            try {
                savedFile = withContext(Dispatchers.IO + NonCancellable) {
                    AssetCropper.save(getApplication(), task, image, region)
                }
            } catch (failure: Exception) {
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                error = failure.message ?: "保存失败，请重试"
            } catch (_: OutOfMemoryError) {
                error = "内存不足，请缩小裁剪区域后重试"
            } finally {
                saving = false
            }
        }
    }
}

@Composable
internal fun CropCanvas(preview: AssetCropper.Preview, region: CropRegion?, enabled: Boolean, onChange: (CropRegion?) -> Unit) {
    val currentRegion by rememberUpdatedState(region)
    val updateRegion by rememberUpdatedState(onChange)
    Image(preview.bitmap.asImageBitmap(), "待裁剪图片", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
    Canvas(Modifier.fillMaxSize().pointerInput(preview, enabled) {
        if (!enabled) return@pointerInput
        val fit = CropImageFit(preview.width, preview.height, size.width.toFloat(), size.height.toFloat())
        var start = Offset.Zero
        var initial: CropRegion? = null
        var corner = -1
        var moving = false
        var active = false
        var anchorX = 0
        var anchorY = 0
        detectDragGestures(
            onDragStart = { point ->
                start = point
                initial = currentRegion
                corner = -1
                moving = false
                val selected = initial
                if (selected != null && selected.width > 0 && selected.height > 0) {
                    val corners = listOf(selected.left to selected.top, selected.right to selected.top,
                        selected.left to selected.bottom, selected.right to selected.bottom)
                    corner = corners.indices.minByOrNull { i ->
                        val (x, y) = corners[i]
                        (Offset(fit.left + x * fit.scale, fit.top + y * fit.scale) - point).getDistance()
                    }?.takeIf { i ->
                        val (x, y) = corners[i]
                        (Offset(fit.left + x * fit.scale, fit.top + y * fit.scale) - point).getDistance() <= 24.dp.toPx()
                    } ?: -1
                    moving = corner < 0 && fit.contains(point.x, point.y) &&
                        fit.imageX(point.x) in selected.left..selected.right && fit.imageY(point.y) in selected.top..selected.bottom
                }
                active = corner >= 0 || fit.contains(point.x, point.y)
                if (active && !moving) {
                    anchorX = if (corner >= 0) { if (corner % 2 == 0) selected!!.right else selected!!.left } else fit.imageX(point.x)
                    anchorY = if (corner >= 0) { if (corner < 2) selected!!.bottom else selected!!.top } else fit.imageY(point.y)
                    if (corner < 0) updateRegion(CropRegion(anchorX, anchorY, anchorX, anchorY))
                }
            },
            onDrag = { change, _ ->
                if (active) {
                    change.consume()
                    updateRegion(if (moving) initial!!.moved(
                        ((change.position.x - start.x) / fit.scale).roundToInt(),
                        ((change.position.y - start.y) / fit.scale).roundToInt(), preview.width, preview.height)
                    else CropRegion.between(anchorX, anchorY, fit.imageX(change.position.x), fit.imageY(change.position.y)))
                }
            },
            onDragEnd = { active = false },
            onDragCancel = { if (active) updateRegion(initial); active = false }
        )
    }) {
        val selected = region ?: return@Canvas
        val fit = CropImageFit(preview.width, preview.height, size.width, size.height)
        val left = fit.left + selected.left * fit.scale
        val top = fit.top + selected.top * fit.scale
        val right = fit.left + selected.right * fit.scale
        val bottom = fit.top + selected.bottom * fit.scale
        val dim = Color(0x3514243B)
        drawRect(dim, Offset.Zero, Size(size.width, top))
        drawRect(dim, Offset(0f, bottom), Size(size.width, size.height - bottom))
        drawRect(dim, Offset(0f, top), Size(left, bottom - top))
        drawRect(dim, Offset(right, top), Size(size.width - right, bottom - top))
        drawRect(Color(AppPalette.PRIMARY), Offset(left, top), Size(right - left, bottom - top), style = Stroke(2.dp.toPx()))
        for (step in 1..2) {
            val x = left + (right - left) * step / 3f
            val y = top + (bottom - top) * step / 3f
            drawLine(Color.White.copy(alpha = 0.4f), Offset(x, top), Offset(x, bottom), 1.dp.toPx())
            drawLine(Color.White.copy(alpha = 0.4f), Offset(left, y), Offset(right, y), 1.dp.toPx())
        }
        listOf(Offset(left, top), Offset(right, top), Offset(left, bottom), Offset(right, bottom)).forEach {
            drawCircle(Color(AppPalette.PRIMARY), 6.dp.toPx(), it)
            drawCircle(Color.White, 6.dp.toPx(), it, style = Stroke(1.dp.toPx()))
        }
    }
}

@Composable
internal fun ExactRegionPage(region: CropRegion, preview: AssetCropper.Preview, minimumSize: Int = 1,
    onDismiss: () -> Unit, onApply: (CropRegion) -> Unit) {
    val imageWidth = preview.width
    val imageHeight = preview.height
    var x by rememberSaveable { mutableStateOf(region.left.toString()) }
    var y by rememberSaveable { mutableStateOf(region.top.toString()) }
    var width by rememberSaveable { mutableStateOf(region.width.toString()) }
    var height by rememberSaveable { mutableStateOf(region.height.toString()) }
    val numbers = listOf(x, y, width, height).map { it.toIntOrNull() }
    val parsed = if (numbers.all { it != null && it in 0..maxOf(imageWidth, imageHeight) })
        CropRegion(numbers[0]!!, numbers[1]!!, numbers[0]!! + numbers[2]!!, numbers[1]!! + numbers[3]!!) else null
    val valid = parsed?.isValid(imageWidth, imageHeight) == true && parsed.width >= minimumSize && parsed.height >= minimumSize
    DetailPage("精确调整", "以原图像素为单位", onDismiss, footer = {
        PrimaryAction("应用选区", valid) { onApply(parsed!!) }
    }, compact = true) {
        InfoNotice("原图尺寸 $imageWidth × $imageHeight px，选区必须完整位于原图范围内。")
        // 四个像素字段保持两列，统一收紧行距和输入框高度。
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixelField("X", x, { x = it }, Modifier.weight(1f))
                PixelField("Y", y, { y = it }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixelField("宽度", width, { width = it }, Modifier.weight(1f))
                PixelField("高度", height, { height = it }, Modifier.weight(1f))
            }
        }
        if (!valid) InfoNotice("选区需在原图范围内，宽高至少为 $minimumSize px", error = true)
        Box(Modifier.fillMaxWidth().height(260.dp).clip(MaterialTheme.shapes.medium).checkerboardBackground()) {
            CropCanvas(preview, parsed?.takeIf { valid }, false) { }
        }
    }
}

@Composable
private fun PixelField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier) {
    DesignField(label, value, onChange, keyboardType = KeyboardType.Number, modifier = modifier, compact = true)
}

/** 裁剪和模板工具共用四项读数，未选择时保留稳定布局。 */
@Composable
internal fun CropValues(region: CropRegion?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("起点 X" to region?.left, "起点 Y" to region?.top, "宽度" to region?.width, "高度" to region?.height).forEach { (label, value) ->
            Surface(
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.surface,
                shape = AppRoundedCornerShape(12.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        label,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                    Text(
                        value?.toString() ?: "—",
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp),
                        maxLines = 1
                    )
                }
            }
        }
    }
}
