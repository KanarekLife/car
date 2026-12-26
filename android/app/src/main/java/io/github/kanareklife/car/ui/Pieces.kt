package io.github.kanareklife.car.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun Text(text: String, modifier: Modifier = Modifier, style: TextStyle = Type.body, color: Color = colors.text, align: TextAlign = TextAlign.Unspecified, lines: Int = Int.MAX_VALUE) =
    BasicText(text, modifier, style.copy(color = color, textAlign = align), maxLines = lines, overflow = TextOverflow.Ellipsis)

@Composable
fun Heading(text: String, modifier: Modifier = Modifier) = Text(text, modifier.padding(top = 14.dp).semantics { heading() }, Type.heading)

@Composable
fun Lead(text: String) = Text(text, color = colors.muted)

enum class Look { QUIET, ACTION, DANGER }

@Composable
fun Button(text: String, modifier: Modifier = Modifier, look: Look = Look.QUIET, enabled: Boolean = true, onClick: () -> Unit) {
    val c = colors
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier.alpha(if (enabled) 1f else .5f).clip(shape)
            .then(if (look == Look.DANGER) Modifier.border(2.dp, c.danger, shape) else Modifier.background(if (look == Look.ACTION) c.action else c.quiet))
            .clickable(enabled, role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Type.strong, color = when (look) { Look.ACTION -> c.onAction; Look.DANGER -> c.danger; else -> c.text }, align = TextAlign.Center)
    }
}

@Composable
fun Link(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Box(modifier.clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
        Text(text, style = Type.strong.copy(textDecoration = TextDecoration.Underline))
    }

@Composable
fun Buttons(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }

@Composable
fun Line(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val rule = colors.grid
    Row(
        modifier.fillMaxWidth().drawBehind { drawLine(rule, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx()) }.heightIn(min = 52.dp).padding(vertical = 6.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically, content = content,
    )
}

@Composable
fun Check(text: String, checked: Boolean, hint: String = "", onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) { onChange(!checked) }.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Checkbox(checked, null, colors = CheckboxDefaults.colors(checkedColor = colors.sign, checkmarkColor = colors.onSign, uncheckedColor = colors.muted))
        Column {
            Text(text)
            if (hint != "") Text(hint, style = Type.small, color = colors.muted)
        }
    }

/** A value that opens a menu. */
@Composable
fun Choice(value: String, options: List<Pair<String, String>>, modifier: Modifier = Modifier, style: TextStyle = Type.strong, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(Modifier.clickable(role = Role.DropdownList) { open = true }.heightIn(min = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(options.find { it.first == value }?.second ?: "Choose", Modifier.weight(1f, false), style, lines = 1)
            Text("▾", style = Type.body)
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { (v, label) -> DropdownMenuItem({ Text(label, style = if (v == value) Type.strong else Type.body) }, { open = false; onChange(v) }) }
        }
    }
}

@Composable
fun Ask(title: String, action: String, onClose: () -> Unit, enabled: Boolean = true, danger: Boolean = false, onConfirm: () -> Unit, content: @Composable ColumnScope.() -> Unit) = AlertDialog(
    onClose,
    { Button(action, look = if (danger) Look.DANGER else Look.ACTION, enabled = enabled, onClick = onConfirm) },
    dismissButton = { Button("Cancel", onClick = onClose) },
    title = { Text(title, style = Type.heading) },
    text = { Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp), content = content) },
    containerColor = colors.page,
    shape = RoundedCornerShape(14.dp),
)

// ---------- the road ----------

@Composable
fun Sign(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().background(colors.sign, RoundedCornerShape(14.dp)).padding(5.dp).border(3.dp, colors.onSign, RoundedCornerShape(10.dp)).padding(horizontal = 16.dp, vertical = 11.dp),
    content = content,
)

@Composable
fun SignLine(name: String, value: String, unit: String = "", arrow: String = "", over: Boolean = false) {
    val ink = if (over) colors.onAction else colors.onSign
    Row(
        Modifier.fillMaxWidth().then(if (over) Modifier.background(colors.action, RoundedCornerShape(6.dp)) else Modifier).padding(horizontal = 6.dp, vertical = 2.dp),
        Arrangement.spacedBy(8.dp), Alignment.Bottom,
    ) {
        if (arrow != "") Text(arrow, Modifier.widthIn(min = 18.dp), Type.sign, ink)
        Text(name, Modifier.weight(1f), Type.sign, ink, lines = 1)
        Text(value, style = Type.sign, color = ink)
        if (unit != "") Text(unit, Modifier.padding(bottom = 2.dp), Type.body.copy(fontWeight = Type.strong.fontWeight), ink)
    }
}

/** Asphalt with the dashed line on its left. */
fun Modifier.road(asphalt: Color, line: Color) = drawBehind {
    drawRect(asphalt)
    val (x, w, dash, step) = listOf(20.dp.toPx(), 6.dp.toPx(), 44.dp.toPx(), 78.dp.toPx())
    var y = 0f
    while (y < size.height) {
        drawRect(line, Offset(x, y), androidx.compose.ui.geometry.Size(w, minOf(dash, size.height - y)))
        y += step
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(colors.surface).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(16.dp, 12.dp),
    Arrangement.spacedBy(4.dp), content = content,
)

@Composable
fun Post(title: String, detail: String, amount: String = "", side: String = "", onClick: (() -> Unit)? = null) = Card(onClick = onClick) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.weight(1f), Type.strong)
        Text(amount, style = Type.body.copy(fontWeight = Type.strong.fontWeight))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(detail, Modifier.weight(1f), Type.small, colors.muted)
        Text(side, style = Type.small, color = colors.muted)
    }
}

/** A page with an asphalt header. */
@Composable
fun Page(title: String, onBack: (() -> Unit)?, action: (@Composable () -> Unit)? = null, below: (@Composable ColumnScope.() -> Unit)? = null, footer: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().background(colors.page)) {
        Header(title, onBack, action, below)
        Column(Modifier.weight(1f).then(if (footer == null) Modifier.imePadding() else Modifier).verticalScroll(rememberScrollState()).padding(20.dp, 14.dp).then(if (footer == null) Modifier.navigationBarsPadding() else Modifier), Arrangement.spacedBy(12.dp), content = content)
        footer?.invoke()
    }

@Composable
fun Header(title: String, onBack: (() -> Unit)?, action: (@Composable () -> Unit)? = null, below: (@Composable ColumnScope.() -> Unit)? = null) =
    Column(Modifier.fillMaxWidth().background(colors.asphalt).statusBarsPadding().padding(20.dp, 10.dp, 20.dp, 14.dp)) {
        Row(Modifier.heightIn(min = 48.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            if (onBack != null) Box(Modifier.clickable(onClickLabel = "Back", role = Role.Button, onClick = onBack).heightIn(min = 48.dp).widthIn(min = 32.dp), contentAlignment = Alignment.CenterStart) { Text("←", style = Type.title, color = colors.onAsphalt) }
            Text(title, Modifier.weight(1f).semantics { heading() }, Type.title.copy(fontSize = Type.sign.fontSize), colors.onAsphalt, lines = 1)
            action?.invoke()
        }
        below?.invoke(this)
    }
