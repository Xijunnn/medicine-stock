package com.yaopin.kucun.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yaopin.kucun.data.ProductQty
import com.yaopin.kucun.data.SlowMover
import com.yaopin.kucun.ui.rememberApp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private data class Period(val label: String, val days: Long)

private val periods = listOf(Period("7天", 7), Period("30天", 30), Period("90天", 90), Period("1年", 365))

private data class Bucket(val label: String, val qty: Int)

private data class Stats(
    val total: Int,
    val byProduct: List<ProductQty>,
    val trend: List<Bucket>,
    val slow: List<SlowMover>,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalysisScreen(onOpenProduct: (Long) -> Unit) {
    val app = rememberApp()
    val dao = app.repo.dao
    var periodIdx by rememberSaveable { mutableIntStateOf(1) }
    val period = periods[periodIdx]
    // Recompute whenever stock changes.
    val tick by remember { dao.observeRecentMovements(1) }.collectAsState(initial = emptyList())

    val stats by produceState<Stats?>(null, periodIdx, tick) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        val start = today.minusDays(period.days - 1)
        val from = start.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val events = dao.outEvents(from, to)

        // Daily buckets up to 30 days, weekly for 90, monthly for a year.
        val trend: List<Bucket> = when {
            period.days <= 30 -> {
                val f = DateTimeFormatter.ofPattern("M/d")
                val map = events.groupBy { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate() }
                (0 until period.days).map { i ->
                    val d = start.plusDays(i)
                    Bucket(f.format(d), map[d]?.sumOf { it.qty } ?: 0)
                }
            }
            period.days <= 90 -> {
                val f = DateTimeFormatter.ofPattern("M/d")
                val weeks = ((period.days + 6) / 7).toInt()
                val sums = IntArray(weeks)
                events.forEach {
                    val d = Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate()
                    val w = (ChronoUnit.DAYS.between(start, d) / 7).toInt().coerceIn(0, weeks - 1)
                    sums[w] += it.qty
                }
                (0 until weeks).map { Bucket(f.format(start.plusDays(it * 7L)), sums[it]) }
            }
            else -> {
                val firstMonth = today.withDayOfMonth(1).minusMonths(11)
                val map = events.groupBy { Instant.ofEpochMilli(it.timestamp).atZone(zone).toLocalDate().withDayOfMonth(1) }
                (0 until 12).map { i ->
                    val m = firstMonth.plusMonths(i.toLong())
                    Bucket("${m.monthValue}月", map[m]?.sumOf { it.qty } ?: 0)
                }
            }
        }
        val slow = dao.productActivity(from)
            .filter { it.stock > 0 }
            .sortedWith(compareBy<SlowMover>({ it.soldInPeriod }, { it.lastOut ?: 0L }))
            .take(20)
        value = Stats(events.sumOf { it.qty }, dao.salesByProduct(from, to), trend, slow)
    }

    Scaffold(topBar = { TopAppBar(title = { Text("销售分析") }) }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                periods.forEachIndexed { i, p ->
                    FilterChip(selected = i == periodIdx, onClick = { periodIdx = i }, label = { Text(p.label) })
                }
            }
            val s = stats ?: return@Column
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.SpaceAround) {
                    Metric("出库总数", "${s.total}", Modifier.weight(1f))
                    Metric("卖出品种", "${s.byProduct.size}", Modifier.weight(1f))
                    Metric("日均出库", String.format("%.1f", s.total.toDouble() / period.days), Modifier.weight(1f))
                }
            }

            Text("出库趋势（数量）", style = MaterialTheme.typography.titleSmall)
            TrendChart(s.trend)

            Text("畅销排行", style = MaterialTheme.typography.titleSmall)
            if (s.byProduct.isEmpty()) Text("这段时间没有出库", style = MaterialTheme.typography.bodySmall)
            val max = s.byProduct.maxOfOrNull { it.qty } ?: 1
            s.byProduct.take(15).forEach { p ->
                Row(Modifier.fillMaxWidth().clickable { onOpenProduct(p.productId) }, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (p.spec.isBlank()) p.name else "${p.name} ${p.spec}",
                        Modifier.width(130.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Box(Modifier.weight(1f).height(18.dp)) {
                        Box(
                            Modifier.fillMaxWidth(p.qty.toFloat() / max).fillMaxHeight()
                                .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp))
                        )
                    }
                    Text("${p.qty}${p.unit}", Modifier.padding(start = 6.dp).width(56.dp), style = MaterialTheme.typography.bodySmall)
                }
            }

            Text("滞销品（有库存、本期卖得最少）", style = MaterialTheme.typography.titleSmall)
            if (s.slow.isEmpty()) Text("没有滞销品", style = MaterialTheme.typography.bodySmall)
            s.slow.forEach { m ->
                Row(Modifier.fillMaxWidth().clickable { onOpenProduct(m.productId) }.padding(vertical = 4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(if (m.spec.isBlank()) m.name else "${m.name}（${m.spec}）")
                        Text(
                            "本期卖出 ${m.soldInPeriod}${m.unit} · " + (m.lastOut?.let {
                                val days = ChronoUnit.DAYS.between(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate(), LocalDate.now())
                                "最后出库 $days 天前"
                            } ?: "从未出库"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("库存 ${m.stock}${m.unit}")
                }
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun TrendChart(buckets: List<Bucket>) {
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val max = maxOf(1, buckets.maxOfOrNull { it.qty } ?: 1)
    Column {
        Text("最高 $max", style = MaterialTheme.typography.labelSmall)
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 2f)
            if (buckets.isEmpty()) return@Canvas
            val slot = size.width / buckets.size
            val barW = slot * 0.7f
            buckets.forEachIndexed { i, b ->
                val h = size.height * b.qty / max
                drawRoundRect(
                    color,
                    topLeft = Offset(i * slot + (slot - barW) / 2, size.height - h),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(3f, 3f),
                )
            }
        }
        if (buckets.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(buckets.first().label, style = MaterialTheme.typography.labelSmall)
            if (buckets.size > 2) Text(buckets[buckets.size / 2].label, style = MaterialTheme.typography.labelSmall)
            Text(buckets.last().label, style = MaterialTheme.typography.labelSmall)
        }
    }
}
