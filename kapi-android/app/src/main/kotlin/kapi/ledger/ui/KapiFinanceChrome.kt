package kapi.ledger.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/** Opt-in finance layout: never restyles legacy destinations by accident. */
@Composable
internal fun KapiFinanceDetail(
    title: String, onBack: () -> Unit, modifier: Modifier = Modifier,
    subtitle: String? = null, close: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    KapiPageSurface(modifier) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            KapiScreenTitle(title = title, subtitle = subtitle, onBack = onBack, close = close)
            Column(Modifier.weight(1f).padding(horizontal = KapiPageMargin).padding(top = 4.dp),
                content = content)
        }
    }
}

@Composable
internal fun FinanceEmpty(title: String, subtitle: String, modifier: Modifier = Modifier) {
    FinancePanel(modifier, spacing = 0.dp) { KapiSectionHeading(title, subtitle) }
}

@Composable
internal fun FinanceMetricPair(first: @Composable () -> Unit, second: @Composable () -> Unit) {
    if (LocalDensity.current.fontScale >= 1.45f) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { first(); second() }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.weight(1f)) { first() }
            Box(Modifier.weight(1f)) { second() }
        }
    }
}

@Composable
internal fun FinanceMetric(label: String, value: String, tint: androidx.compose.ui.graphics.Color? = null) {
    val v = kapiVisual()
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = v.secondary, style = MaterialTheme.typography.labelMedium)
        Text(value, color = tint ?: v.ink, style = MoneyMedium)
    }
}

@Composable
internal fun FinancePanel(
    modifier: Modifier = Modifier, prominent: Boolean = false, spacing: androidx.compose.ui.unit.Dp = 0.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    KapiPanel(modifier.fillMaxWidth(), prominent = prominent) {
        Column(Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(spacing), content = content)
    }
}
