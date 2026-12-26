package io.github.kanareklife.car.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kanareklife.car.core.num
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

/** Round steps that cover a range. */
fun ticks(lo: Double, top: Double, count: Int = 4): List<Double> {
    val hi = if (top > lo) top else lo + maxOf(1.0, abs(lo) * .1)
    val raw = (hi - lo) / count
    val p = 10.0.pow(floor(log10(raw)))
    val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).map { it * p }.first { it >= raw * .999 }
    val start = floor(lo / step + 1e-9)
    return generateSequence(0) { it + 1 }.map { (start + it) * step }.takeWhileInclusive { it < hi - step * 1e-9 }.toList()
}

private fun <T> Sequence<T>.takeWhileInclusive(go: (T) -> Boolean) = sequence {
    for (x in this@takeWhileInclusive) {
        yield(x)
        if (!go(x)) break
    }
}

private fun digits(t: List<Double>) = when {
    t.any { abs(it * 10 - (it * 10).roundToLong()) > 1e-6 } -> 2
    t.any { abs(it - it.roundToLong()) > 1e-6 } -> 1
    else -> 0
}

class Table(val head: List<String>, val rows: List<List<String>>)

@Composable
fun Figure(title: String, note: String = "", table: Table, chart: @Composable ColumnScope.() -> Unit) {
    var asTable by remember { mutableStateOf(false) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Heading(title, Modifier.weight(1f))
            Link(if (asTable) "Chart" else "Table", Modifier.padding(start = 12.dp, top = 14.dp)) { asTable = !asTable }
        }
        if (note != "") Lead(note)
        if (asTable) DataTable(table) else chart()
    }
}

@Composable
fun DataTable(t: Table) = Column {
    if (t.head.any { it != "" }) Line { t.head.forEachIndexed { i, h -> Text(h, Modifier.weight(1f), Type.small, colors.muted, if (i > 0) TextAlign.End else TextAlign.Start) } }
    t.rows.take(200).forEach { r -> Line { r.forEachIndexed { i, c -> Text(c, Modifier.weight(1f), Type.small, align = if (i > 0) TextAlign.End else TextAlign.Start) } } }
}

class ChartPoint(val x: Float, val y: Double, val tip: String)

private fun DrawScope.label(m: TextMeasurer, text: String, style: TextStyle, x: Float, y: Float, align: Float) {
    val l = m.measure(text, style)
    drawText(l, topLeft = Offset((x - l.size.width * align).coerceIn(0f, maxOf(0f, size.width - l.size.width)), y - l.size.height / 2))
}

/** One series over time. The lowest, highest and last values are written at their points; tapping or dragging shows others. */
@Composable
fun LineChart(points: List<ChartPoint>, first: String, last: String, label: (Double) -> String = { num(it, 1) }) {
    val c = colors
    val m = rememberTextMeasurer()
    var at by remember(points) { mutableStateOf<Int?>(null) }
    val t = ticks(points.minOf { it.y }, points.maxOf { it.y })
    val axis = Type.small.copy(fontSize = 13.sp, color = c.muted)
    val bold = Type.strong.copy(fontSize = 15.sp, color = c.text)
    val (x0, x1) = points.first().x to maxOf(points.last().x, points.first().x + 1)
    Text(at?.let { points[it].tip } ?: "", Modifier.heightIn(min = 24.dp), Type.small)
    Canvas(
        Modifier.fillMaxWidth().height(220.dp)
            .semantics { contentDescription = "Line chart. Last ${label(points.last().y)}, lowest ${label(points.minOf { it.y })}, highest ${label(points.maxOf { it.y })}" }
            .pointerInput(points) {
                fun pick(x: Float) = points.indices.minBy { abs(34.dp.toPx() + (points[it].x - x0) / (x1 - x0) * (size.width - 58.dp.toPx()) - x) }
                detectTapGestures { at = pick(it.x) }
            }
            .pointerInput(points) {
                detectHorizontalDragGestures { change, _ -> at = points.indices.minBy { abs(34.dp.toPx() + (points[it].x - x0) / (x1 - x0) * (size.width - 58.dp.toPx()) - change.position.x) } }
            },
    ) {
        val l = 34.dp.toPx().coerceAtLeast(t.maxOf { m.measure(num(it, digits(t)), axis).size.width } + 8.dp.toPx())
        val r = 24.dp.toPx()
        fun px(x: Float) = l + (x - x0) / (x1 - x0) * (size.width - l - r)
        fun py(y: Double) = (size.height - 40.dp.toPx() - (y - t.first()) / (t.last() - t.first()) * (size.height - 64.dp.toPx())).toFloat()
        t.forEach {
            drawLine(c.grid, Offset(l, py(it)), Offset(size.width - r, py(it)), 1.dp.toPx())
            label(m, num(it, digits(t)), axis, l - 8.dp.toPx(), py(it), 1f)
        }
        label(m, first, axis, l, size.height - 8.dp.toPx(), 0f)
        label(m, last, axis, size.width - r, size.height - 8.dp.toPx(), 1f)
        val path = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(px(p.x), py(p.y)) else lineTo(px(p.x), py(p.y)) } }
        drawPath(path, c.mark, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
        fun dot(i: Int, r: Float) {
            drawCircle(c.page, (r + 2).dp.toPx(), Offset(px(points[i].x), py(points[i].y)))
            drawCircle(c.mark, r.dp.toPx(), Offset(px(points[i].x), py(points[i].y)))
        }
        val low = points.indices.minBy { points[it].y }
        val high = points.indices.maxBy { points[it].y }
        listOf(points.lastIndex, high, low).distinct().filter { it == points.lastIndex || size.width - r - px(points[it].x) > 44.dp.toPx() }.forEach {
            dot(it, 4f)
            val below = points[it].y == points[low].y && points[low].y != points[high].y
            label(m, label(points[it].y), bold, px(points[it].x), py(points[it].y) + (if (below) 16 else -16).dp.toPx(), if (px(points[it].x) < l + 20.dp.toPx()) 0f else .5f)
        }
        at?.let {
            drawLine(c.muted, Offset(px(points[it].x), 0f), Offset(px(points[it].x), size.height - 40.dp.toPx()), 1.dp.toPx())
            dot(it, 5f)
        }
    }
}

class Column(val short: String, val value: Double, val tip: String)

@Composable
fun ColumnChart(bars: List<Column>) {
    val c = colors
    val m = rememberTextMeasurer()
    var at by remember(bars) { mutableStateOf<Int?>(null) }
    val t = ticks(0.0, maxOf(1.0, bars.maxOf { it.value }))
    val axis = Type.small.copy(fontSize = 13.sp, color = c.muted)
    val top = bars.indices.maxBy { bars[it].value }
    Text(at?.let { bars[it].tip } ?: "Highest: ${bars[top].tip}", Modifier.heightIn(min = 24.dp), Type.small)
    Canvas(
        Modifier.fillMaxWidth().height(200.dp).semantics { contentDescription = "Column chart. Highest: ${bars[top].tip}" }
            .pointerInput(bars) {
                detectTapGestures { p ->
                    val l = 44.dp.toPx()
                    at = ((p.x - l) / ((size.width - l) / bars.size)).toInt().coerceIn(bars.indices)
                }
            },
    ) {
        val l = 44.dp.toPx()
        val slot = (size.width - l) / bars.size
        val w = (slot - 2.dp.toPx()).coerceIn(1f, 34.dp.toPx())
        fun py(y: Double) = (size.height - 28.dp.toPx() - maxOf(0.0, y) / t.last() * (size.height - 40.dp.toPx())).toFloat()
        t.forEach {
            drawLine(c.grid, Offset(l, py(it)), Offset(size.width, py(it)), 1.dp.toPx())
            label(m, num(it, digits(t)), axis, l - 6.dp.toPx(), py(it), 1f)
        }
        val every = maxOf(1, (40.dp.toPx() / slot).toInt() + 1)
        bars.forEachIndexed { i, b ->
            val x = l + slot * i + (slot - w) / 2
            val r = CornerRadius(minOf(4.dp.toPx(), w / 2, py(0.0) - py(b.value)))
            val shape = Path().apply { addRoundRect(RoundRect(androidx.compose.ui.geometry.Rect(Offset(x, py(b.value)), Size(w, py(0.0) - py(b.value))), topLeft = r, topRight = r)) }
            drawPath(shape, c.mark, alpha = if (at == null || at == i) 1f else .45f)
            if ((bars.lastIndex - i) % every == 0) label(m, b.short, axis, x + w / 2, size.height - 10.dp.toPx(), .5f)
        }
    }
}

@Composable
fun Bars(rows: List<Triple<String, Long, String>>) {
    val max = maxOf(1, rows.maxOf { it.second })
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { (name, value, text) ->
            Row(Modifier.heightIn(min = 30.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                Text(name, Modifier.width(96.dp), Type.small)
                Box(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth((value.toFloat() / max).coerceIn(.005f, 1f)).height(14.dp).background(colors.mark, RoundedCornerShape(0.dp, 4.dp, 4.dp, 0.dp)))
                }
                Text(text, style = Type.small)
            }
        }
    }
}
