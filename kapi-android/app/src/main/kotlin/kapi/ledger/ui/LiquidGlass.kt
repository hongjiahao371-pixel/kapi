package kapi.ledger.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

object Glass {
    val BLUR = 18.dp
    val BAR_RADIUS = 32.dp
    val BAR_H_MARGIN = 16.dp
    val BAR_HEIGHT = 64.dp
}

/** 单份页面由 hazeSource 捕获，操作层只模糊自身范围，不重建第二份页面。 */
@Composable
fun GlassSurface(
    hazeState: HazeState,
    modifier: Modifier = Modifier,
    dark: Boolean = LocalKapiDark.current,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(Glass.BAR_RADIUS)
    // 官网凝光示例保留背景的色彩与层次；白色只提亮，不盖成实体白板。
    val tint = if (dark) Color(0xFF24272D).copy(alpha = 0.44f) else Color.White.copy(alpha = 0.42f)
    val style = remember(dark) {
        HazeStyle(
            backgroundColor = if (dark) Color(0xFF12151B) else Color(0xFFF4F5F7),
            tint = HazeTint(tint), blurRadius = Glass.BLUR, noiseFactor = 0.012f,
            fallbackTint = HazeTint(tint.copy(alpha = 0.88f)),
        )
    }
    var touch by remember { mutableStateOf<Offset?>(null) }
    var lastTouch by remember { mutableStateOf(Offset.Zero) }
    val glow by animateFloatAsState(
        if (touch != null) 1f else 0f,
        spring(dampingRatio = 0.82f, stiffness = 460f), label = "condensedLight",
    )
    Box(
        modifier.shadow(3.dp, shape, ambientColor = Color(0x18141820), spotColor = Color(0x22141820))
            .clip(shape).hazeEffect(state = hazeState, style = style) {
                // The blurred layer has no readable text. Half-resolution sampling keeps
                // the optical effect while cutting its input pixel area to a quarter.
                inputScale = HazeInputScale.Fixed(0.5f)
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        // 仅观察，不消费事件，子按钮保留点击、滑动取消和读屏操作。
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        touch = event.changes.firstOrNull { it.pressed }?.position
                        touch?.let { lastTouch = it }
                    }
                }
            },
    ) {
        Canvas(Modifier.matchParentSize()) {
            val radius = Glass.BAR_RADIUS.toPx()
            val rim = Color.White.copy(alpha = if (dark) 0.22f else 0.64f)
            val lowerRim = if (dark) Color.White.copy(alpha = 0.07f) else Color(0xFF515766).copy(alpha = 0.13f)
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(rim, Color.Transparent, lowerRim)),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius),
                style = Stroke(0.7.dp.toPx()),
            )
            if (glow > 0.01f) {
                // 漫反射随手指位置移动；边缘同步受光，松手后柔和消散。
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color.White.copy(alpha = 0.46f * glow), Color.White.copy(alpha = 0.16f * glow), Color.Transparent),
                        center = lastTouch, radius = size.width * 0.33f,
                    ), radius = size.width * 0.33f, center = lastTouch,
                )
                drawRoundRect(
                    brush = Brush.radialGradient(listOf(Color.White.copy(alpha = 0.75f * glow), Color.Transparent),
                        center = lastTouch, radius = size.width * 0.40f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius),
                    style = Stroke(1.dp.toPx()),
                )
            }
        }
        content()
    }
}

/** 中性底色承载信息；浅色光场在玻璃下形成层次，不铺满蓝色装饰光。 */
@Composable
fun LiquidBackground(
    modifier: Modifier = Modifier,
    dark: Boolean = LocalKapiDark.current,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.fillMaxSize().drawWithCache {
        val base = if (dark) Color(0xFF111620) else Color(0xFFEEF2F9)
        val warm = Brush.radialGradient(
            listOf(Color(0xFFEAE5DF).copy(alpha = if (dark) 0.03f else 0.12f), Color.Transparent),
            center = Offset(-size.width * 0.12f, size.height * 0.22f), radius = size.width * 0.90f,
        )
        val cool = Brush.radialGradient(
            listOf(Color(0xFFDDE9FC).copy(alpha = if (dark) 0.05f else 0.20f), Color.Transparent),
            center = Offset(size.width * 1.06f, size.height * 0.30f), radius = size.width * 1.05f,
        )
        onDrawBehind { drawRect(base);drawRect(warm);drawRect(cool) }
    }, content = content)
}

/** 内容分组使用薄的半透材质，让操作层和信息层各自清楚。 */
@Composable
fun SurfaceCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    dark: Boolean = LocalKapiDark.current,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier.clip(shape)
            .background(if (dark) Color(0xFF1F2836) else Color(0xFFFCFDFF)),
        content = content,
    )
}

/** 汇总材质保留底层光场，薄描边表达边界，文字保持清楚。 */
@Composable
fun CondensedCard(
    modifier: Modifier = Modifier,
    dark: Boolean = LocalKapiDark.current,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(22.dp)
    val colors = if (dark) listOf(Color(0xFF3C414B).copy(alpha = 0.44f), Color(0xFF282D36).copy(alpha = 0.32f))
        else listOf(Color.White.copy(alpha = 0.94f), Color.White.copy(alpha = 0.70f))
    Box(
        modifier.clip(shape).background(Brush.linearGradient(colors))
            .drawBehind {
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = if (dark) 0.24f else 0.90f), Color.Transparent)),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(22.dp.toPx()),
                    style = Stroke(0.7.dp.toPx()),
                )
            }, content = content,
    )
}

/** 柔性反馈：横向微伸、纵向受压，松手带少量惯性回弹。 */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.glassClickable(
    enabled: Boolean = true,
    role: Role? = null,
    pressedScale: Float = 0.982f,
    onClickLabel: String? = null,
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        if (pressed && enabled && !LocalKapiReducedMotion.current) pressedScale else 1f,
        spring(dampingRatio = 0.74f, stiffness = 520f),
        label = "pressScale",
    )
    return this.graphicsLayer { scaleX = 1f + (1f - scale) * 0.22f; scaleY = scale }
        .combinedClickable(
            enabled = enabled, interactionSource = interaction,
            indication = androidx.compose.material3.ripple(), role = role,
            onClickLabel = onClickLabel, onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick, onClick = onClick,
        )
}
