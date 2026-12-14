package kapi.ledger.ui

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Shared only by the native Kapi pages that opt into this design. */
@Immutable
internal data class KapiVisual(
    val canvas: Color, val surface: Color, val raised: Color, val line: Color,
    val ink: Color, val secondary: Color, val accent: Color, val onAccent: Color,
    val activeFill: Color, val dark: Boolean,
)

internal val KapiPanelShape = RoundedCornerShape(24.dp)
internal val KapiMajorShape = RoundedCornerShape(28.dp)
internal val KapiActionShape = RoundedCornerShape(18.dp)
internal val KapiPrimaryActionShape = RoundedCornerShape(percent = 50)
internal val KapiControlGap = 8.dp
internal val KapiPageMargin = 16.dp

@Composable
internal fun kapiVisual(): KapiVisual = if (LocalKapiDark.current) KapiVisual(
    canvas = Color(0xFF111620), surface = Color(0xFF1F2836), raised = Color(0xFF293648),
    line = Color(0xFF3D4B61), ink = Color(0xFFF1F5FC), secondary = Color(0xFFB3C1D6),
    accent = Color(0xFF94BBFF), onAccent = Color(0xFF102340),
    activeFill = Color(0xFF304968), dark = true,
) else KapiVisual(
    canvas = Color(0xFFEEF2F9), surface = Color(0xFFFCFDFF), raised = Color(0xFFE5EDF9),
    line = Color(0xFFD1DDED), ink = Color(0xFF14233A), secondary = Color(0xFF495E79),
    accent = Color(0xFF214FAE), onAccent = Color.White,
    activeFill = Color(0xFFDDE9FD), dark = false,
)

private val LocalKapiReducedMotion = staticCompositionLocalOf { false }

@Composable
internal fun KapiMotionPolicy(content: @Composable () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    fun read() = runCatching {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) <= 0f
    }.getOrDefault(false)
    var reduced by remember(resolver) { mutableStateOf(read()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { reduced = read() }
        }
        val registered = runCatching {
            resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        }.isSuccess
        onDispose { if (registered) runCatching { resolver.unregisterContentObserver(observer) } }
    }
    CompositionLocalProvider(LocalKapiReducedMotion provides reduced, content = content)
}

@Composable
internal fun KapiPageSurface(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxSize().background(kapiVisual().canvas), content = content)
}

@Composable
internal fun Modifier.kapiPanelSurface(prominent: Boolean = false, floating: Boolean = false): Modifier {
    val v = kapiVisual()
    val shape = if (prominent || floating) KapiMajorShape else KapiPanelShape
    val drop = if (floating) 7.dp else if (prominent) 3.dp else 0.dp
    return this.shadow(drop, shape, ambientColor = Color(0x2A19395E), spotColor = Color(0x3B19395E))
        .clip(shape).background(v.surface)
        .border(if (floating) 1.dp else .8.dp,
            Brush.verticalGradient(listOf(if (v.dark) v.line else Color.White, v.line)), shape)
}

@Composable
internal fun KapiPanel(
    modifier: Modifier = Modifier, prominent: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.kapiPanelSurface(prominent), content = content)
}

@Composable
internal fun KapiSectionHeading(title: String, subtitle: String? = null, modifier: Modifier = Modifier) {
    val v = kapiVisual()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            color = v.ink, modifier = Modifier.semantics { heading() })
        subtitle?.takeIf(String::isNotBlank)?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = v.secondary)
        }
    }
}

@Composable
internal fun KapiScreenTitle(
    title: String, subtitle: String? = null, modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null, backLabel: String = "返回", close: Boolean = false,
    onTitleClick: (() -> Unit)? = null, titleClickLabel: String? = null,
    horizontalPadding: Dp = KapiPageMargin,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val v = kapiVisual()
    val large = LocalDensity.current.fontScale >= 1.55f
    Row(modifier.fillMaxWidth().padding(start = horizontalPadding, end = horizontalPadding, top = 5.dp, bottom = 8.dp)
        .heightIn(min = 52.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        onBack?.let { back ->
            KapiIconAction(onClick = back) {
                Icon(if (close) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = backLabel, tint = v.ink)
            }
        }
        val titleSource = remember { MutableInteractionSource() }
        val titleAction = if (onTitleClick == null) Modifier else Modifier
            .kapiControlFeedback(titleSource, KapiActionShape)
            .clickable(titleSource, ripple(), onClickLabel = titleClickLabel,
                role = Role.Button, onClick = onTitleClick)
        Column(Modifier.weight(1f).then(titleAction), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.headlineMedium.copy(
                fontSize = if (large) 21.sp else 26.sp, fontWeight = FontWeight.SemiBold),
                color = v.ink, maxLines = if (large) 2 else 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).semantics { heading() })
                if (onTitleClick != null) {
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = v.secondary,
                        modifier = Modifier.size(17.dp))
                }
            }
            subtitle?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = v.secondary)
            }
        }
        trailing()
    }
}

/**
 * Precomputed samples of exp(-r² / 2σ²), evaluated out to 3σ and normalized to zero
 * at the cutoff. Interpolating 24 intervals gives the GPU a soft local Gaussian mask
 * without blurring surface content, allocating a bitmap or requiring a newer Android API.
 */
private val KapiGaussianLight = run {
    val cutoff = exp(-4.5)
    Array(25) { i ->
        val t = i / 24f
        val weight = ((exp(-4.5 * t * t) - cutoff) / (1.0 - cutoff)).toFloat()
        t to Color.White.copy(alpha = weight)
    }
}

/** Give pale controls headroom for the translucent white spot without a beveled rim. */
private fun kapiMatteFace(face: Color) = lerp(face, Color(0xFFD6E0EA), .53f)

/** Press feedback never owns activation; the existing Compose semantics and clicks do. */
@Composable
internal fun Modifier.kapiControlFeedback(
    source: MutableInteractionSource,
    shape: Shape = KapiActionShape,
    selected: Boolean = false,
    strong: Boolean = false,
    fill: Color? = null,
    enabled: Boolean = true,
    outlineSelection: Boolean = true,
    raisedCap: Boolean = false,
    utilityEdge: Boolean = false,
    dockContact: Boolean = false,
): Modifier {
    val v = kapiVisual()
    val reduced = LocalKapiReducedMotion.current
    // The fixed dock may depart on release. Show the same soft mask sooner while it is still under the finger.
    val contactEnergy = if (dockContact) .80f else .56f
    val contactSpread = if (dockContact) .24f else .08f
    val light = remember(source) { Animatable(0f) }
    val spread = remember(source) { Animatable(0f) }
    val compression = remember(source) { Animatable(0f) }
    var spot by remember(source) { mutableStateOf<Offset?>(null) }
    var down by remember(source) { mutableStateOf(false) }
    LaunchedEffect(source, enabled, reduced, dockContact) {
        down = false
        light.snapTo(0f)
        spread.snapTo(0f)
        compression.snapTo(0f)
        if (!enabled) return@LaunchedEffect
        var active: PressInteraction.Press? = null
        var motion: Job? = null
        source.interactions.collect { event ->
            when (event) {
                is PressInteraction.Press -> {
                    active = event
                    spot = event.pressPosition.takeIf { it.x.isFinite() && it.y.isFinite() }
                    down = true
                    motion?.cancel()
                    if (!reduced) motion = launch {
                        light.snapTo(contactEnergy)
                        spread.snapTo(contactSpread)
                        launch { spread.animateTo(1f, tween(128, easing = LinearOutSlowInEasing)) }
                        launch { compression.animateTo(1f, tween(92, easing = LinearOutSlowInEasing)) }
                        light.animateTo(1f, tween(88, easing = LinearOutSlowInEasing))
                    }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    val press = when (event) {
                        is PressInteraction.Release -> event.press
                        is PressInteraction.Cancel -> event.press
                        else -> error("Handled only press end")
                    }
                    if (active !== press) return@collect
                    active = null
                    down = false
                    motion?.cancel()
                    if (!reduced) motion = launch {
                        val canceled = event is PressInteraction.Cancel
                        launch { compression.animateTo(0f, tween(if (canceled) 68 else 116, easing = LinearOutSlowInEasing)) }
                        if (!canceled) {
                            // Keep a short genuine tap legible without delaying its click.
                            if (light.value < contactEnergy) light.snapTo(contactEnergy)
                            launch { spread.animateTo(1f, tween(90, easing = LinearOutSlowInEasing)) }
                            delay(14)
                        }
                        light.animateTo(0f, tween(if (canceled) 65 else 152, easing = LinearOutSlowInEasing))
                    }
                }
            }
        }
    }
    return graphicsLayer {
        val force = if (enabled && !reduced) compression.value.coerceIn(0f, 1f) else 0f
        scaleX = 1f - .011f * force
        scaleY = 1f - (if (strong) .038f else .032f) * force
    }.clip(shape).drawWithCache {
        val edge = shape.createOutline(size, layoutDirection, this)
        val minDim = size.minDimension
        val maxDim = size.maxDimension
        // 3σ outer radius. A broad contact patch blooms locally and fades to zero.
        val spotStart = max(24.dp.toPx(), minDim * .82f)
        val spotEnd = min(maxDim * .88f, minDim * 1.62f).coerceAtLeast(spotStart + 1f)
        val diffuseFill = fill?.let {
            if (!v.dark && !strong && enabled && it.alpha >= .96f && it.luminance() > .86f)
                kapiMatteFace(it)
            else it
        }
        val lightAlpha = when {
            strong && !v.dark -> .19f  // Preserve white label contrast on the blue action.
            strong -> .26f
            v.dark -> .24f
            else -> .94f
        }
        // The motion is applied to the same small cap that is visible at rest.
        val capFace = if (raisedCap) Brush.verticalGradient(listOf(
            if (v.dark) Color(0xFFA4C8FF) else Color(0xFF2B58B8),
            fill ?: v.accent,
            if (v.dark) Color(0xFF83A8EB) else Color(0xFF1C46A3),
        )) else null
        val capRim = if (raisedCap) Brush.verticalGradient(listOf(
            Color.White.copy(alpha = if (v.dark) .46f else .34f),
            Color.White.copy(alpha = .02f),
            Color(0xFF112C53).copy(alpha = if (v.dark) .29f else .51f),
        )) else null
        onDrawWithContent {
            // Put all blooming paint behind text/icons and clip it to this exact control.
            if (capFace != null && capRim != null) {
                drawRect(capFace)
                drawOutline(edge, capRim, style = Stroke(2.5.dp.toPx()))
            } else if (diffuseFill != null) drawRect(diffuseFill)
            if (selected && outlineSelection) {
                drawOutline(edge, v.accent.copy(alpha = if (v.dark) .65f else .41f), style = Stroke(1.55.dp.toPx()))
            }
            if (utilityEdge && !selected) {
                drawOutline(edge, v.line.copy(alpha = if (enabled) .82f else .45f),
                    style = Stroke(1.6.dp.toPx()))
            }
            val energy = when {
                !enabled -> 0f
                reduced -> if (down) (if (dockContact) contactEnergy else .66f) else 0f
                else -> light.value.coerceIn(0f, 1f)
            }
            if (energy > .01f && minDim > 0f) {
                val touch = spot ?: center
                val contact = Offset(touch.x.coerceIn(0f, size.width), touch.y.coerceIn(0f, size.height))
                val phase = if (reduced) .62f else spread.value.coerceIn(0f, 1f)
                val radius = spotStart + (spotEnd - spotStart) * phase
                // Local light comes through the matte surface at the actual touch coordinate.
                // No rim lighting, perimeter stroke, shadow strip, or content/backdrop blur.
                drawRect(Brush.radialGradient(*KapiGaussianLight, center = contact, radius = radius),
                    alpha = energy * lightAlpha)
            }
            drawContent()
        }
    }
}

// Keep keyboard focus/hover feedback, but omit the M3 press ripple on top of the new material.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KapiNativeIndication(content: @Composable () -> Unit) {
    val focusOnly = remember {
        RippleConfiguration(rippleAlpha = RippleAlpha(
            draggedAlpha = .12f, focusedAlpha = .14f, hoveredAlpha = .08f, pressedAlpha = 0f,
        ))
    }
    CompositionLocalProvider(LocalRippleConfiguration provides focusOnly, content = content)
}

internal enum class KapiActionTone { Primary, Secondary, Utility, Quiet }

@Composable
internal fun KapiVisualAction(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    tone: KapiActionTone = KapiActionTone.Secondary, selected: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
    shape: Shape = if (tone == KapiActionTone.Primary) KapiPrimaryActionShape else KapiActionShape,
    iconAndText: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val v = kapiVisual()
    val source = remember { MutableInteractionSource() }
    val solid = tone == KapiActionTone.Primary
    val fill = when { solid -> v.accent; selected -> v.activeFill
        tone == KapiActionTone.Quiet -> Color.Transparent
        tone == KapiActionTone.Utility -> if (v.dark) v.raised else Color(0xFFF7F9FC)
        else -> v.raised }
    // The typographic box is centered already. In plain action labels the ink sits
    // about 1dp below its visual center. Rebalance, rather than add, existing padding.
    // A mixed icon+label keeps the original centered group and untouched padding.
    val actionPadding = remember(contentPadding, iconAndText) {
        if (iconAndText) contentPadding else {
            val lift = minOf(1.dp, contentPadding.calculateTopPadding())
            object : PaddingValues by contentPadding {
                override fun calculateTopPadding() = contentPadding.calculateTopPadding() - lift
                override fun calculateBottomPadding() = contentPadding.calculateBottomPadding() + lift
            }
        }
    }
    KapiNativeIndication {
        Button(onClick = onClick, enabled = enabled, shape = shape, elevation = null,
            modifier = modifier.heightIn(min = 48.dp).kapiControlFeedback(
                source, shape, selected && enabled, solid,
                fill = if (enabled) fill else when (tone) {
                    KapiActionTone.Quiet -> Color.Transparent
                    KapiActionTone.Utility -> v.surface
                    else -> v.line
                },
                enabled = enabled, raisedCap = solid && enabled, utilityEdge = tone == KapiActionTone.Utility,
            ),
            interactionSource = source, contentPadding = actionPadding,
            colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent,
                contentColor = if (solid) v.onAccent else if (selected && !v.dark) v.accent else v.ink,
                disabledContainerColor = Color.Transparent, disabledContentColor = v.secondary), content = content)
    }
}

@Composable
internal fun KapiIconAction(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    active: Boolean = false, content: @Composable () -> Unit,
) {
    val v = kapiVisual()
    val source = remember { MutableInteractionSource() }
    KapiNativeIndication {
        IconButton(onClick = onClick, enabled = enabled, interactionSource = source,
            modifier = modifier.size(48.dp).border(.8.dp,
                Brush.verticalGradient(listOf(
                    if (v.dark) v.line.copy(alpha = .8f) else Color.White,
                    v.line.copy(alpha = if (v.dark) .48f else .60f),
                )), CircleShape)
                .kapiControlFeedback(source, CircleShape, selected = active && enabled, fill = v.surface,
                    enabled = enabled),
            content = content)
    }
}

@Composable
internal fun KapiSegments(
    labels: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    if (labels.isEmpty()) return
    val v = kapiVisual()
    val reduced = LocalKapiReducedMotion.current
    val tint = if (v.dark) v.activeFill else v.surface
    val density = LocalDensity.current
    val rowHeight = if (density.fontScale >= 1.55f) 61.dp else 50.dp
    val type = MaterialTheme.typography.labelLarge
    val normal = type.copy(fontWeight = FontWeight.Medium)
    val selectedType = type.copy(fontWeight = FontWeight.SemiBold)
    val showDecorativeCheck = density.fontScale < 1.8f
    val measurer = rememberTextMeasurer()
    // Measured once for the current text styles and font scale, not during the animation.
    val labelWidths = remember(labels, normal, selectedType, measurer, showDecorativeCheck) {
        if (!showDecorativeCheck) emptyList() else labels.map { label ->
            val input = AnnotatedString(label)
            maxOf(
                measurer.measure(input, style = normal, softWrap = false, maxLines = 1).size.width,
                measurer.measure(input, style = selectedType, softWrap = false, maxLines = 1).size.width,
            )
        }
    }
    val checkSize = 15.dp
    val checkGap = 4.dp
    val segmentShape = RoundedCornerShape(20.dp)
    KapiNativeIndication {
        BoxWithConstraints(modifier.fillMaxWidth().height(rowHeight).clip(KapiPrimaryActionShape)
            .background(v.raised).border(.65.dp, v.line.copy(alpha = .72f), KapiPrimaryActionShape).selectableGroup()) {
            val interval = maxWidth / labels.size
            val position by animateDpAsState(interval * selectedIndex.coerceIn(labels.indices),
                animationSpec = if (reduced) snap() else spring(dampingRatio = .80f, stiffness = 290f),
                label = "Kapi-segment-indicator")
            if (selectedIndex in labels.indices) {
                Box(Modifier.offset(x = position).width(interval).fillMaxHeight().padding(3.dp)
                    .shadow(1.2.dp, segmentShape, ambientColor = Color(0x46163360), spotColor = Color(0x46163360))
                    .clip(segmentShape).background(if (v.dark) tint else kapiMatteFace(tint))
                    .border(.75.dp, if (v.dark) v.line else v.line.copy(alpha = .82f), segmentShape))
            }
            Row(Modifier.fillMaxSize().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                labels.forEachIndexed { index, label ->
                    val active = index == selectedIndex
                    val source = remember { MutableInteractionSource() }
                    Row(Modifier.weight(1f).fillMaxHeight().kapiControlFeedback(source, segmentShape,
                        enabled = enabled, outlineSelection = false)
                        .selectable(selected = active, onClick = { onSelect(index) }, enabled = enabled,
                            role = Role.Tab, interactionSource = source, indication = ripple()),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        // Keep text on the cell's centerline in both states. Omit the
                        // decorative check (not the selected state) when it would cost a line.
                        val keepCheckSpace = showDecorativeCheck && with(density) {
                            labelWidths[index] + ((checkSize + checkGap) * 2 + 2.dp).roundToPx() <= interval.roundToPx()
                        }
                        if (keepCheckSpace) {
                            Box(Modifier.size(checkSize), contentAlignment = Alignment.Center) {
                                if (active) Icon(Icons.Filled.Check, contentDescription = null, tint = v.accent)
                            }
                            Spacer(Modifier.width(checkGap))
                        }
                        Text(label, style = if (active) selectedType else normal, textAlign = TextAlign.Center,
                            color = if (!active) v.secondary else if (v.dark) v.ink else v.accent, maxLines = 2)
                        if (keepCheckSpace) Spacer(Modifier.width(checkSize + checkGap))
                    }
                }
            }
        }
    }
}

/** A custom control, e.g. a digit, uses the same tactile source and focus as the default buttons. */
@Composable
internal fun KapiTapSurface(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    shape: Shape = KapiActionShape, fill: Color? = null, role: Role = Role.Button,
    onClickLabel: String? = null, strong: Boolean = false,
    dockContact: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val container = fill ?: kapiVisual().surface
    KapiNativeIndication {
        Box(modifier.heightIn(min = 48.dp).kapiControlFeedback(
            source, shape, strong = strong, fill = container, enabled = enabled,
            raisedCap = enabled && strong && shape == KapiPrimaryActionShape,
            dockContact = dockContact,
        ).clickable(source, ripple(), enabled, onClickLabel, role, onClick),
            contentAlignment = Alignment.Center, content = content)
    }
}

@Composable
internal fun KapiVisualRow(
    title: String, subtitle: String? = null, onClick: () -> Unit, modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
) {
    val v = kapiVisual()
    val source = remember { MutableInteractionSource() }
    androidx.compose.material3.Surface(
        onClick = onClick, color = Color.Transparent, shape = KapiActionShape, interactionSource = source,
        modifier = modifier.fillMaxWidth().heightIn(min = 56.dp).kapiControlFeedback(source),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            leading?.invoke()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium), color = v.ink)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = v.secondary) }
            }
            if (trailing != null) trailing() else
                Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = v.secondary, modifier = Modifier.size(18.dp))
        }
    }
}
