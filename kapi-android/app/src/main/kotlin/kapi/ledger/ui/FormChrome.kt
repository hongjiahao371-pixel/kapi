package kapi.ledger.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kapi.ledger.data.AccountEntity

/** One modal material, bounded scroll area and stationary actions for every third-level form.
 * Own insets explicitly: edge-to-edge Android dialogs do not reliably resize for the IME. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FormDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    containerColor: Color = Surface,
    shape: Shape = MaterialTheme.shapes.extraLarge,
) {
    val reduced = LocalKapiReducedMotion.current
    val progress = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(reduced) { progress.animateTo(1f, tween(if (reduced) 0 else 240,easing=androidx.compose.animation.core.CubicBezierEasing(.2f,0f,0f,1f))) }
    Dialog(onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BoxWithConstraints(Modifier.fillMaxSize()
            .pointerInput(onDismissRequest) { detectTapGestures { onDismissRequest() } }
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.ime))
            .padding(horizontal = 24.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center) {
            val dark = LocalKapiDark.current
            Column(modifier.widthIn(max = 440.dp).fillMaxWidth().heightIn(max = maxHeight)
                .pointerInput(Unit) { detectTapGestures { } }
                .graphicsLayer {
                    alpha = progress.value
                    scaleX = .96f + .04f * progress.value
                    scaleY = scaleX
                    translationY = (1f - progress.value) * 12.dp.toPx()
                }.clip(shape)
                .background(Brush.verticalGradient(listOf(
                    containerColor, if (dark) Color(0xFF252B35) else Color(0xFFF5F7FB))))
                .border(.8.dp, if (dark) Color.White.copy(alpha = .16f) else Color.White, shape)
                .padding(20.dp)) {
                title?.let {
                    CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.titleLarge,
                        LocalContentColor provides Ink) { Box(Modifier.fillMaxWidth().padding(bottom = 18.dp)) { it() } }
                }
                text?.let {
                    Box(Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState())) {
                        CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyMedium,
                            LocalContentColor provides InkSoft) { it() }
                    }
                    Spacer(Modifier.height(18.dp))
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}

@Composable
internal fun DialogConfirmButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    destructive: Boolean = false, content: @Composable RowScope.() -> Unit) {
    AppPrimaryButton(onClick, modifier.heightIn(min = 48.dp).widthIn(min = 96.dp), enabled,
        shape = androidx.compose.foundation.shape.CircleShape,
        colors = if (destructive) ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer)
        else ButtonDefaults.buttonColors(containerColor = Brand, contentColor = MaterialTheme.colorScheme.onPrimary),
        content = content)
}

@Composable
internal fun DialogDismissButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit) {
    AppTextButton(onClick, modifier.heightIn(min = 48.dp).widthIn(min = 80.dp), enabled,
        shape = androidx.compose.foundation.shape.CircleShape, colors = ButtonDefaults.textButtonColors(contentColor = InkSoft),
        content = content)
}

/** Quiet filled fields with a single focus outline, shared by pages, sheets and dialogs. */
@Composable
internal fun FormField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    shape: Shape = MaterialTheme.shapes.medium,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f),
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f),
        focusedBorderColor = Brand,
        unfocusedBorderColor = Color.Transparent,
        focusedLabelColor = BrandDeep,
        unfocusedLabelColor = InkSoft,
    ),
) {
    OutlinedTextField(value, onValueChange, modifier.fillMaxWidth(), enabled, readOnly, textStyle,
        label, placeholder, leadingIcon, trailingIcon, supportingText = supportingText,
        isError = isError, visualTransformation = visualTransformation, keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions, singleLine = singleLine, maxLines = maxLines,
        minLines = minLines, shape = shape, colors = colors)
}

@Composable
internal fun ChoiceChip(selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = MaterialTheme.shapes.small) {
    FilterChip(selected, onClick, label, modifier.heightIn(min = 44.dp), enabled,
        shape = shape, border = FilterChipDefaults.filterChipBorder(enabled, selected,
            borderColor = Color.Transparent, selectedBorderColor = Brand.copy(alpha = .32f)),
        colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f),
            labelColor = InkSoft, selectedContainerColor = BrandSoft, selectedLabelColor = BrandDeep))
}

/** The same account selector in transfers and refunds; only the selected account stays in the form. */
@Composable
internal fun AccountPickerField(label: String, accounts: List<AccountEntity>, selected: String,
    compact: Boolean = false, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val choices = remember(accounts, selected) { accounts.sortedByDescending { it.id == selected } }
    val accountName = accounts.firstOrNull { it.id == selected }?.name ?: "选择账户"
    val show = { focus.clearFocus(); keyboard?.hide(); open = true }
    if (compact) {
        KapiTapSurface(onClick = show, shape = KapiPrimaryActionShape, onClickLabel = "切换" + label) {
            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(accountName, style = MaterialTheme.typography.titleMedium, color = Ink,
                    modifier = Modifier.weight(1f, fill=false), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Icon(Icons.Filled.ExpandMore, null, tint = InkSoft, modifier = Modifier.size(18.dp))
            }
        }
    } else SettingsChoiceRow(accountName, label, false, onClick = show, trailing = { Text("›", color = InkSoft) })
    if (open) FormDialog(onDismissRequest = { open = false }, title = { Text(label) },
        text = {
            LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(choices, key = { it.id }) { account ->
                    SettingsChoiceRow(account.name, if (selected == account.id) "当前账户" else "选择此账户",
                        selected == account.id, onClick = { onSelect(account.id); open = false })
                }
            }
        }, confirmButton = { DialogDismissButton(onClick = { open = false }) { Text("取消") } })
}

/** Full-page editors use the same background and entry motion as second-level navigation. */
@Composable internal fun FullPageDialog(onDismiss:()->Unit, closing:Boolean=false, onClosed:()->Unit=onDismiss, content:@Composable ()->Unit) {
    val reduced = LocalKapiReducedMotion.current
    val progress=remember { Animatable(if (reduced) 1f else 0f) }
    val closed by rememberUpdatedState(onClosed)
    LaunchedEffect(closing, reduced) { progress.animateTo(if(closing) 0f else 1f,tween(if(reduced) 0 else if(closing) 220 else 280,easing=androidx.compose.animation.core.CubicBezierEasing(.2f,0f,0f,1f))); if(closing) closed() }
    Dialog(onDismiss,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        val view=LocalView.current
        val dark=LocalKapiDark.current
        SideEffect {
            // This dialog owns a separate window; keep its system icons in the app's theme.
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                WindowCompat.getInsetsController(window,view).apply {
                    isAppearanceLightStatusBars=!dark
                    isAppearanceLightNavigationBars=!dark
                }
            }
        }
        LiquidBackground(Modifier.fillMaxSize().background(Paper),dark=dark) {
            Box(Modifier.fillMaxSize().graphicsLayer { alpha=progress.value;translationY=(1f-progress.value)*24.dp.toPx() }) { content() }
        }
    }
}
