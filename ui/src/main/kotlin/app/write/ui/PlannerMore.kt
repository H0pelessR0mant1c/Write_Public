package app.write.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.write.core.model.PlannerSetup
import app.write.core.model.Tracker
import app.write.core.model.TrackerKind

/** A sheet over the whole screen, for the planner's settings sheets. */
@Composable
private fun PlanSheet(title: String, tag: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    val p = LocalPalette.current
    LocalPlatform.current.BackHandler(true, onClose)
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(indication = null, interactionSource = null, onClick = onClose), contentAlignment = Alignment.Center) {
        Column(Modifier.padding(16.dp).widthIn(max = 480.dp).heightIn(max = 760.dp).clip(RoundedCornerShape(16.dp)).background(p.bg).border(1.dp, p.line, RoundedCornerShape(16.dp))
            .clickable(indication = null, interactionSource = null) {}.padding(18.dp).testTag(tag)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = Type.h2, color = p.fg, modifier = Modifier.weight(1f))
                Pill("Done", on = true, onClick = onClose)
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 6.dp)) { content() }
        }
    }
}

private val sectionNames = mapOf("schedule" to "Schedule", "top" to "Top three", "todos" to "To-dos", "notes" to "Notes", "trackers" to "Trackers")

/** "Arrange this page": the day's sections and the trackers, in your order, with any you don't use hidden. */
@Composable
fun ArrangeSheet(setup: PlannerSetup, onSave: (PlannerSetup) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    PlanSheet("Arrange this page", "arrange-sheet", onClose) {
        SectionLabel("Sections")
        val order = (setup.sections + PlannerSetup.DEFAULT_SECTIONS).distinct().filter { it in PlannerSetup.DEFAULT_SECTIONS }
        order.forEachIndexed { i, key ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(sectionNames[key] ?: key, style = Type.body, color = if (key in setup.hidden) p.muted else p.fg, modifier = Modifier.weight(1f))
                IconButton(Icons.chevronUp, "Move ${sectionNames[key]} up", size = 32.dp, enabled = i > 0) {
                    onSave(setup.copy(sections = order.toMutableList().also { l -> l[i] = l[i - 1]; l[i - 1] = key }))
                }
                IconButton(Icons.chevronDown, "Move ${sectionNames[key]} down", size = 32.dp, enabled = i < order.lastIndex) {
                    onSave(setup.copy(sections = order.toMutableList().also { l -> l[i] = l[i + 1]; l[i + 1] = key }))
                }
                Spacer(Modifier.width(6.dp))
                Switch(key !in setup.hidden) { on -> onSave(setup.copy(hidden = if (on) setup.hidden - key else setup.hidden + key)) }
            }
        }
        if (setup.trackers.size > 1) {
            SectionLabel("Trackers")
            setup.trackers.forEachIndexed { i, t ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t.name, style = Type.body, color = p.fg, modifier = Modifier.weight(1f))
                    IconButton(Icons.chevronUp, "Move ${t.name} up", size = 32.dp, enabled = i > 0) {
                        onSave(setup.copy(trackers = setup.trackers.toMutableList().also { l -> l[i] = l[i - 1]; l[i - 1] = t }))
                    }
                    IconButton(Icons.chevronDown, "Move ${t.name} down", size = 32.dp, enabled = i < setup.trackers.lastIndex) {
                        onSave(setup.copy(trackers = setup.trackers.toMutableList().also { l -> l[i] = l[i + 1]; l[i + 1] = t }))
                    }
                }
            }
            Text("Add or remove trackers with Edit trackers.", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** A tracker's own limits: a goal or a limit to keep under, a budget and its period, the day's water, the doses. */
@Composable
fun TrackerSettingsSheet(t: Tracker, setup: PlannerSetup, onSave: (PlannerSetup) -> Unit, onClose: () -> Unit) {
    val p = LocalPalette.current
    fun save(n: Tracker) = onSave(setup.copy(trackers = setup.trackers.map { if (it.id == t.id) n else it }))
    fun num(s: String) = s.replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 }
    fun fmt(x: Double) = if (x == Math.floor(x)) x.toLong().toString() else x.toString()
    PlanSheet(t.name, "tracker-settings", onClose) {
        when (t.kind) {
            TrackerKind.WATER -> {
                var goal by remember { mutableStateOf(fmt(setup.waterGoal / 1000.0)) }
                Text("How much to drink in a day.", style = Type.small, color = p.muted)
                Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1.5, 2.0, 2.5, 3.0, 3.5).forEach { l -> Chip("$l L", setup.waterGoal == (l * 1000).toInt()) { goal = fmt(l); onSave(setup.copy(waterGoal = (l * 1000).toInt())) } }
                }
                LabeledInput("Your own (litres)", goal, { v -> goal = v.take(5); num(v)?.takeIf { it in 0.2..10.0 }?.let { onSave(setup.copy(waterGoal = (it * 1000).toInt())) } },
                    modifier = Modifier.testTag("water-goal"))
                Text("Glass 250 ml · bottle 500 ml · mug 350 ml · tumbler 1.2 L: tap the container on the tile to change it.", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 6.dp))
            }
            TrackerKind.MONEY -> {
                var budget by remember { mutableStateOf(if (t.limit > 0) fmt(t.limit) else "") }
                Text("A budget to keep to. The tile shows what's left.", style = Type.small, color = p.muted)
                LabeledInput("Budget (${setup.currency.trim()})", budget, { v -> budget = v.take(10); save(t.copy(limit = num(v) ?: 0.0)) }, modifier = Modifier.testTag("budget"))
                Text("Each", style = Type.small, color = p.muted, modifier = Modifier.padding(top = 8.dp))
                Segmented(listOf("day" to "Day", "week" to "Week", "month" to "Month"), t.unit.ifEmpty { "month" }, Modifier.fillMaxWidth(), fill = true) { save(t.copy(unit = it)) }
            }
            TrackerKind.CHECKS -> {
                val items = remember { mutableStateListOf<Pair<String, String>>().apply { t.options.forEachIndexed { i, o -> add(o to t.times.getOrElse(i) { "" }) } } }
                fun commit() = save(t.copy(options = items.map { it.first.trim() }.filter { it.isNotEmpty() },
                    times = items.filter { it.first.isNotBlank() }.map { it.second.trim() }))
                Text(if (t.id == "meds") "Each dose, and when you take it (as many as you need in a day)." else "The items, and a time for each if it has one.", style = Type.small, color = p.muted)
                items.forEachIndexed { i, (name, time) ->
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { Field(name, { v -> items[i] = v.take(40) to time; commit() }, if (t.id == "meds") "Vitamin D" else "Item") }
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.width(84.dp)) { Field(time, { v -> items[i] = name to v.filter { c -> c.isDigit() || c == ':' }.take(5); commit() }, "08:00") }
                        IconButton(Icons.close, "Remove", size = 30.dp) { items.removeAt(i); commit() }
                    }
                }
                Pill(if (t.id == "meds") "Add a dose" else "Add an item", icon = Icons.plus) { items.add("" to "") }
            }
            else -> {
                var goal by remember { mutableStateOf(if (t.goal > 0) fmt(t.goal) else "") }
                var limit by remember { mutableStateOf(if (t.limit > 0) fmt(t.limit) else "") }
                Text("A goal to reach, or a limit to keep under (or both).", style = Type.small, color = p.muted)
                LabeledInput("Goal", goal, { v -> goal = v.take(8); save(t.copy(goal = num(v) ?: 0.0)) }, modifier = Modifier.testTag("goal"))
                LabeledInput("Limit", limit, { v -> limit = v.take(8); save(t.copy(limit = num(v) ?: 0.0)) }, modifier = Modifier.testTag("limit"))
            }
        }
    }
}

/** A small label over a field (the tag goes on the field itself, so it can be found and typed into). */
@Composable
private fun LabeledInput(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Text(label, style = Type.small, color = p.muted, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
    Field(value, onChange, label, modifier = modifier)
}
