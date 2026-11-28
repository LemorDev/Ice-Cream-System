package com.icecreampost.pos.ui.screen.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.icecreampost.pos.core.time.parsePosTimestamp
import com.icecreampost.pos.data.remote.dto.PosNetIncomeDayDto
import com.icecreampost.pos.data.remote.dto.PosNetIncomeDto
import com.icecreampost.pos.ui.component.businessZone
import com.icecreampost.pos.ui.component.formatMoney
import com.icecreampost.pos.ui.component.formatReceiptTime
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

internal data class NetIncomeDay(val date: LocalDate, val cents: Long)

internal fun netIncomeDays(
    closings: List<PosNetIncomeDayDto>,
    today: LocalDate,
    days: Int,
): List<NetIncomeDay> {
    require(days == 7 || days == 30)
    val start = today.minusDays((days - 1).toLong())
    return closings.mapNotNull { closing ->
        runCatching { LocalDate.parse(closing.businessDate) }.getOrNull()
            ?.takeIf { it in start..today }
            ?.let { NetIncomeDay(it, closing.netIncomeCents) }
    }.sortedBy { it.date }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun HomeNetIncome(
    report: PosNetIncomeDto?,
    amountsVisible: Boolean,
    syncing: Boolean,
    onSync: () -> Unit,
) {
    var days by rememberSaveable { mutableIntStateOf(7) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val today = LocalDate.now(businessZone)
    val closings = remember(report, today, days) { netIncomeDays(report?.days.orEmpty(), today, days) }
    val caption = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Net income", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Text("From synced IMS closings", style = MaterialTheme.typography.bodySmall, color = caption)
            when {
                !amountsVisible -> Text("Amounts hidden", style = MaterialTheme.typography.bodyMedium)
                report == null -> {
                    Text(
                        if (syncing) "Checking for synced closings…" else "Sync with IMS to load closed days.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (!syncing) TextButton(onClick = onSync) { Text("Sync now") }
                }
                else -> {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf(7, 30).forEachIndexed { index, option ->
                            SegmentedButton(
                                selected = days == option,
                                onClick = { days = option },
                                shape = SegmentedButtonDefaults.itemShape(index, 2),
                                icon = {},
                                colors = SegmentedButtonDefaults.colors(
                                    activeContainerColor = MaterialTheme.colorScheme.primary,
                                    activeContentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                            ) { Text("$option days") }
                        }
                    }
                    if (closings.isEmpty()) {
                        Text("No synced closings in this period.", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        val start = today.minusDays((days - 1).toLong())
                        val dateFormat = remember { DateTimeFormatter.ofPattern("MMM d", Locale.getDefault()) }
                        Text(formatMoney(closings.sumOf { it.cents }), style = MaterialTheme.typography.headlineMedium)
                        Text(
                            if (closings.size == 1) "1 synced closing" else "${closings.size} synced closings",
                            style = MaterialTheme.typography.bodySmall,
                            color = caption,
                        )
                        NetIncomeTrend(closings, start, days)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(start.format(dateFormat), style = MaterialTheme.typography.labelSmall, color = caption)
                            Text(today.format(dateFormat), style = MaterialTheme.typography.labelSmall, color = caption)
                        }
                        Text(
                            "Dashed line marks zero. Gaps show days without a synced closing.",
                            style = MaterialTheme.typography.bodySmall,
                            color = caption,
                        )
                        TextButton(onClick = { expanded = !expanded }) {
                            Text(if (expanded) "Hide daily amounts" else "Show daily amounts")
                        }
                        if (expanded) {
                            closings.asReversed().forEach { closing ->
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(closing.date.format(dateFormat), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                    Text(formatMoney(closing.cents), style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                    val updatedAt = remember(report.updatedAt) {
                        runCatching { formatReceiptTime(parsePosTimestamp(report.updatedAt).toString()) }.getOrNull()
                    }
                    updatedAt?.let { Text("Updated $it", style = MaterialTheme.typography.bodySmall, color = caption) }
                }
            }
        }
    }
}

@Composable
private fun NetIncomeTrend(closings: List<NetIncomeDay>, start: LocalDate, days: Int) {
    val lineColor = MaterialTheme.colorScheme.primary
    val baseline = MaterialTheme.colorScheme.outline
    val low = minOf(0L, closings.minOf { it.cents })
    val high = maxOf(0L, closings.maxOf { it.cents })
    Canvas(Modifier.fillMaxWidth().height(88.dp)) {
        val inset = 5.dp.toPx()
        val width = (size.width - 2 * inset).coerceAtLeast(0f)
        val height = size.height - 2 * inset
        fun y(cents: Long): Float {
            val fraction = if (high == low) 0.5f else ((cents - low).toDouble() / (high - low)).toFloat()
            return size.height - inset - height * fraction
        }
        val zero = y(0)
        drawLine(
            baseline,
            start = Offset(inset, zero),
            end = Offset(inset + width, zero),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
        )
        val points = closings.map { closing ->
            val offset = ChronoUnit.DAYS.between(start, closing.date)
            Offset(inset + width * offset / (days - 1), y(closing.cents))
        }
        closings.zipWithNext().forEachIndexed { index, (left, right) ->
            if (left.date.plusDays(1) == right.date) {
                drawLine(lineColor, points[index], points[index + 1], strokeWidth = 2.dp.toPx())
            }
        }
        points.forEach { point -> drawCircle(lineColor, radius = 3.dp.toPx(), center = point) }
    }
}
