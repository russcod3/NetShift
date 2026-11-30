package edu.cs312.netshift.ui.test

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import edu.cs312.netshift.model.MeasurementPhase
import edu.cs312.netshift.model.MeasurementState
import edu.cs312.netshift.ui.theme.LocalUiMotion
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun NetworkTestMeter(
    state: MeasurementState,
    title: String,
    detail: String,
    connectionName: String = "Wi-Fi",
    locationName: String = "",
) {
    val colors = MaterialTheme.colorScheme
    val progress = meterStageProgress(state)
    val largeText = LocalDensity.current.fontScale >= 1.5f
    val accent = if (connectionName == "Mobile data") colors.tertiary else colors.secondary

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TestMetadata("CONNECTION", connectionName, Modifier.weight(1f))
            TestMetadata("TEST SERVER", "Cloudflare", Modifier.weight(1f))
        }
        Surface(
            color = colors.surfaceContainerLow,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, colors.outlineVariant),
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(Modifier.size(7.dp), shape = CircleShape, color = accent) {}
                    Text(when (state.phase) {
                        MeasurementPhase.COMPLETE -> "TEST COMPLETE"
                        MeasurementPhase.PARTIAL -> "PARTIAL RESULT"
                        MeasurementPhase.CANCELLED -> "TEST CANCELLED"
                        MeasurementPhase.FAILED -> "TEST FAILED"
                        else -> "LIVE TEST"
                    }, style = MaterialTheme.typography.labelSmall, color = accent,
                        letterSpacing = 1.5.sp)
                    if (!largeText && locationName.isNotBlank()) Text(locationName, Modifier.weight(1f),
                        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (largeText && locationName.isNotBlank()) Text(locationName,
                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                BoxWithConstraints {
                    if (maxWidth >= 520.dp && !largeText) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            DownloadGauge(state, accent, Modifier.weight(1.15f))
                            LiveMetrics(state, accent, false, Modifier.weight(1f))
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            DownloadGauge(state, accent, Modifier.fillMaxWidth())
                            LiveMetrics(state, accent, largeText, Modifier.fillMaxWidth())
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Text("${state.probesAttempted}/${state.probesPlanned}", style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.semantics { contentDescription = "HTTP checks completed" })
                }
                val progressModifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "Network test stage progress"
                    progressBarRangeInfo = progress?.let { ProgressBarRangeInfo(it, 0f..1f) }
                        ?: ProgressBarRangeInfo.Indeterminate
                }
                if (!state.isTerminal) {
                    if (progress == null) {
                        if (LocalUiMotion.current) LinearProgressIndicator(modifier = progressModifier, color = accent)
                        else LinearProgressIndicator(progress = { 0f }, modifier = progressModifier, color = accent)
                    } else LinearProgressIndicator(progress = { progress }, modifier = progressModifier, color = accent)
                }
                Text(if (state.isTerminal) "Download and HTTP checks · upload not tested" else "Live readings · upload not tested",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TestMetadata(label: String, value: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun DownloadGauge(state: MeasurementState, accent: Color, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val speed = state.downloadMbps
    val scale = speedGaugeMaxMbps(speed)
    val target = ((speed ?: 0.0) / scale).toFloat().coerceIn(0f, 1f)
    val fraction by animateFloatAsState(target, tween(if (LocalUiMotion.current) 300 else 0), label = "Download speed")
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = colors.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.Medium)
    val largeText = LocalDensity.current.fontScale >= 1.5f
    Box(modifier.aspectRatio(if (largeText) 1f else 1.35f), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize().semantics {
            contentDescription = "Download speed gauge"
            stateDescription = speed?.let {
                "${liveNumber(it)} megabits per second, ${if (state.isTerminal) "measured" else "live"} average"
            }
                ?: "Waiting for download measurement"
        }) {
            val center = Offset(size.width / 2f, size.height * .55f)
            val radius = size.width * if (largeText) .43f else .35f
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2, radius * 2)
            // A quiet network grid adds depth without competing with the readings.
            val spacing = 12.dp.toPx()
            for (column in -9..9) for (row in -7..7) {
                val x = column * spacing
                val y = row * spacing
                if (x * x + y * y < radius * radius * .82f) {
                    drawCircle(accent.copy(alpha = .09f), 1.dp.toPx(), center + Offset(x, y))
                }
            }
            drawArc(colors.surfaceVariant, 150f, 240f, false, topLeft, arcSize,
                style = Stroke(17.dp.toPx(), cap = StrokeCap.Butt))
            if (fraction > 0f) drawArc(Brush.sweepGradient(listOf(accent, colors.primary, accent), center),
                150f, fraction * 240f, false, topLeft, arcSize,
                style = Stroke(17.dp.toPx(), cap = StrokeCap.Butt))
            for (index in 0..20) {
                val radians = Math.toRadians((150 + index * 12).toDouble())
                val direction = Offset(cos(radians).toFloat(), sin(radians).toFloat())
                val outer = radius - 14.dp.toPx()
                drawLine(colors.onSurfaceVariant.copy(alpha = if (index % 4 == 0) .6f else .25f),
                    center + direction * outer,
                    center + direction * (outer - if (index % 4 == 0) 7.dp.toPx() else 3.dp.toPx()),
                    strokeWidth = 1.dp.toPx())
                if (!largeText && index % 4 == 0) {
                    val label = textMeasurer.measure((scale * index / 20).toInt().toString(), labelStyle)
                    val position = center + direction * (radius + 23.dp.toPx())
                    drawText(label, topLeft = position - Offset(label.size.width / 2f, label.size.height / 2f))
                }
            }
            if (speed != null) {
                val angle = Math.toRadians((150f + fraction * 240f).toDouble())
                val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                val tangent = Offset(-direction.y, direction.x)
                val tip = center + direction * (radius + 12.dp.toPx())
                val base = center + direction * (radius - 20.dp.toPx())
                val pointer = Path().apply {
                    moveTo(tip.x, tip.y)
                    val left = base + tangent * 6.dp.toPx()
                    val right = base - tangent * 6.dp.toPx()
                    lineTo(left.x, left.y)
                    lineTo(right.x, right.y)
                    close()
                }
                drawCircle(accent.copy(alpha = .18f), 14.dp.toPx(), center + direction * radius)
                drawPath(pointer, colors.onSurface)
                drawCircle(accent, 3.dp.toPx(), center + direction * radius)
            }
        }
        Column(Modifier.padding(top = 22.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("DOWNLOAD", style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant, letterSpacing = 1.5.sp)
            Text(speed?.let(::liveNumber) ?: "—", fontSize = if (largeText) 32.sp else 42.sp,
                lineHeight = if (largeText) 38.sp else 48.sp,
                fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
            Text("Mbps", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        Text(when {
            speed != null && state.isTerminal -> "Measured average"
            speed != null -> "Live average"
            state.isTerminal -> "No download result"
            else -> "Waiting for download"
        },
            Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp),
            style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun LiveMetrics(state: MeasurementState, accent: Color, stacked: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val probing = state.phase == MeasurementPhase.PROBING
    val latencyDetail = when {
        state.latencyMedianMs != null -> if (probing) "Live median" else "Median response time"
        probing -> "Waiting for a response"
        state.probesAttempted > 0 -> "No successful response"
        else -> "Waiting for checks"
    }
    val jitterDetail = when {
        state.jitterMs != null -> if (probing) "Live variation" else "Response variation"
        state.probesAttempted >= state.probesPlanned -> "Not enough adjacent responses"
        else -> "Waiting for adjacent responses"
    }
    val checkDetail = state.probeLossPercent?.let { "${liveNumber(it)}% failed" }
        ?: if (state.isTerminal) "Incomplete checks" else "Checks in progress"
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (stacked) {
            LiveMetric("HTTP RESPONSE", state.latencyMedianMs?.let(::liveNumber), "ms", latencyDetail, colors.tertiary)
            LiveMetric("JITTER", state.jitterMs?.let(::liveNumber), "ms", jitterDetail, colors.primary)
            LiveMetric("DOWNLOAD", state.downloadMbps?.let(::liveNumber), "Mbps",
                String.format(Locale.getDefault(), "%.1f MB received", state.downloadBytes / 1_000_000.0), accent)
            LiveMetric("HTTP CHECKS", "${state.probesSucceeded}/${state.probesAttempted}", "passed", checkDetail, accent)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LiveMetric("HTTP RESPONSE", state.latencyMedianMs?.let(::liveNumber), "ms", latencyDetail,
                    colors.tertiary, Modifier.weight(1f))
                LiveMetric("JITTER", state.jitterMs?.let(::liveNumber), "ms", jitterDetail,
                    colors.primary, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LiveMetric("DOWNLOAD", state.downloadMbps?.let(::liveNumber), "Mbps",
                    String.format(Locale.getDefault(), "%.1f MB received", state.downloadBytes / 1_000_000.0),
                    accent, Modifier.weight(1f))
                LiveMetric("HTTP CHECKS", "${state.probesSucceeded}/${state.probesAttempted}", "passed", checkDetail,
                    accent, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun LiveMetric(label: String, value: String?, unit: String, detail: String, accent: Color, modifier: Modifier = Modifier.fillMaxWidth()) {
    Surface(modifier, color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .65f),
        shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(12.dp).heightIn(min = 88.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = accent, letterSpacing = .5.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
                Text(value ?: "—", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(unit, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(bottom = 3.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun liveNumber(value: Double): String = String.format(Locale.getDefault(), "%.1f", value)

/** Keep fast connections on the dial rather than clipping their measured value at 100 Mbps. */
internal fun speedGaugeMaxMbps(speed: Double?): Double =
    if (speed != null && speed.isFinite() && speed > 100.0) ceil(speed / 100.0) * 100.0 else 100.0
