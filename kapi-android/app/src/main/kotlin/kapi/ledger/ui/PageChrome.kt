package kapi.ledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Same title baseline, touch target and system insets on every settings destination. */
@Composable
internal fun PageHeader(title: String, onBack: (() -> Unit)? = null,
    close: Boolean = false, backDescription: String = "返回", modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null) {
    if(onBack==null && trailing==null) {
        Row(modifier.fillMaxWidth().height(72.dp).padding(horizontal=20.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(title,style=MaterialTheme.typography.headlineMedium,fontSize=28.sp,
                fontWeight=androidx.compose.ui.text.font.FontWeight.SemiBold,color=Ink,
                maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        return
    }
    Row(modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (onBack == null) Spacer(Modifier.width(48.dp))
        else AppIconButton(onClick = onBack) {
            Icon(if (close) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = backDescription, tint = Ink)
        }
        Text(title, style = MaterialTheme.typography.titleLarge, color = Ink,
            modifier = Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailing == null) Spacer(Modifier.width(48.dp))
        else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { trailing() }
    }
}

@Composable
internal fun DetailPage(title: String, onBack: () -> Unit, modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
        PageHeader(title, onBack)
        Column(Modifier.weight(1f).padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 16.dp),
            content = content)
    }
}

/** One content material and inset for account, permission, budget, rules and backup panels. */
@Composable
internal fun SettingsPanel(modifier: Modifier = Modifier,
    spacing: androidx.compose.ui.unit.Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit) {
    SurfaceCard(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(spacing), content = content)
    }
}

/** Options share their text rhythm, selection outline and press feedback across settings. */
@Composable
internal fun SettingsChoiceRow(title: String, subtitle: String, selected: Boolean,
    onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    val shape = MaterialTheme.shapes.medium
    Row(Modifier.fillMaxWidth().clip(shape)
        .background(if (selected) BrandSoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .35f))
        .border(1.dp, if (selected) Brand.copy(alpha = .35f) else androidx.compose.ui.graphics.Color.Transparent, shape)
        .semantics { this.selected = selected }
        .glassClickable(role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick)
        .padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (selected) BrandDeep else Ink)
            Spacer(Modifier.height(3.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = InkSoft)
        }
        Spacer(Modifier.width(10.dp))
        if (selected) Icon(Icons.Filled.CheckCircle, null, tint = Brand, modifier = Modifier.size(20.dp))
        trailing()
    }
}

@Composable
internal fun ExpandableHelp(title: String, content: @Composable () -> Unit) {
    var expanded by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    AppTextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 8.dp)) {
        Text(if (expanded) "$title · 收起" else "$title  ›", style = MaterialTheme.typography.bodySmall)
    }
    androidx.compose.animation.AnimatedVisibility(expanded) { Column { content() } }
}
