package app.phonedropwarning

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Lives only for this edit session. Restoring the list also restores the original position.
private data class Removal(val name: String, val before: ActionLabels, val selectedPlan: TrialPlan?)

@Composable
internal fun ActionChoices(
    lab: TestSession, plan: TrialPlan, alarm: Boolean, onChange: (TrialPlan) -> Unit,
    managing: Boolean, onManage: (Boolean) -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }
    var undo by remember { mutableStateOf<Removal?>(null) }
    val actions = lab.actions
    val names = remember(actions) { fixedActions + actions.names }
    val editable = !lab.busy && !lab.savingActions && !lab.actionsUnavailable
    // A historical record can refer to a removed action. Show that choice in the
    // editor without putting the label back into persistent storage.
    val visible = if (!managing && plan.action != "未分类" && plan.action !in names)
        names + plan.action else names

    fun finishManaging() {
        onManage(false)
        undo = null
    }
    BackHandler(managing) { finishManaging() }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                Heading(if (alarm) "报警时的动作" else "接下来做什么", Symbol.TEST)
            }
            if (lab.actionsUnavailable) {
                TextButton({ resetting = true }, enabled = !lab.busy && !lab.savingActions) { Text("重置动作列表") }
            } else if (managing || actions.names.isNotEmpty()) {
                TextButton({
                    if (managing) finishManaging() else onManage(true)
                }, enabled = editable, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    if (!managing) {
                        Mark(Symbol.EDIT, size = 15)
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(if (managing) "完成" else "管理")
                }
            }
        }
        ActionGrid(visible, plan.action, managing, !lab.busy, editable) { name ->
            when {
                name == null -> adding = true
                !managing -> onChange(plan.selectAction(name))
                name in actions.names -> {
                    val selected = plan.takeIf { it.action == name }
                    undo = Removal(name, actions, selected)
                    lab.saveActions(actions.remove(name))
                    if (selected != null) onChange(plan.selectAction(fixedActions.first()))
                }
            }
        }
        if (managing) {
            val removed = undo?.takeIf { it.name !in actions.names }
            Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                    Hint(if (removed == null) "点带减号的标签即可移除" else "已移除「${removed.name}」")
                }
                if (removed != null) {
                    TextButton({
                        lab.saveActions(removed.before)
                        removed.selectedPlan?.let(onChange)
                    }, enabled = editable) { Text("撤销") }
                }
            }
        }
        lab.actionError?.let { Hint(it, colors.error) }
    }
    if (adding) {
        LabelDialog("添加动作", "", onDismiss = { adding = false }, kind = "动作", existingActions = names) { name ->
            adding = false
            if (name !in names) {
                lab.saveActions(actions.add(name))
                // Adding a name never overwrites the user's current test settings.
                onChange(plan.copy(action = name))
            } else onChange(plan.selectAction(name))
        }
    }
    if (resetting) {
        AlertDialog(onDismissRequest = { resetting = false },
            title = { Text("重置动作列表？") },
            text = { Text("将用初始标签替换无法读取的动作列表。历史记录和已保存的实验配置都会保留。") },
            confirmButton = {
                TextButton({
                    lab.resetActions()
                    resetting = false
                }, enabled = !lab.busy && !lab.savingActions) { Text("确认重置", color = colors.error) }
            },
            dismissButton = { TextButton({ resetting = false }) { Text("取消") } })
    }
}

// null is the add button, distinct even from a custom action named “添加动作”.
private data class Tile(val name: String?, val span: Int)

private fun actionRows(names: List<String>, columns: Int, managing: Boolean): List<List<Tile>> {
    val rows = mutableListOf<List<Tile>>()
    var row = mutableListOf<Tile>()
    var remaining = columns
    fun append(tile: Tile) {
        if (tile.span > remaining) {
            rows += row
            row = mutableListOf()
            remaining = columns
        }
        row.add(tile)
        remaining -= tile.span
    }
    for (name in names) {
        val span = when {
            name.length <= 5 -> 1
            name.length <= 11 -> 2
            else -> columns
        }
        append(Tile(name, span))
    }
    if (!managing) append(Tile(null, 1))
    rows += row
    return rows
}

@Composable
private fun ActionGrid(
    names: List<String>, current: String, managing: Boolean, enabled: Boolean,
    editable: Boolean, choose: (String?) -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth.value / fontScale < 225f) 2 else 3
        val compact = maxWidth.value / fontScale < 285f && columns == 3
        val rows = remember(names, columns, managing) { actionRows(names, columns, managing) }
        val gap = if (compact) 7.dp else 8.dp
        val width = (maxWidth - gap * (columns - 1)) / columns
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            rows.forEach { row ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { (name, span) ->
                        key(name) {
                            val removable = managing && name != null && name !in fixedActions
                            ActionTile(
                                name, compact, !managing && name == current, removable,
                                enabled = when {
                                    name == null || removable -> editable
                                    else -> enabled && !managing
                                },
                                modifier = Modifier.width(width * span + gap * (span - 1)).fillMaxHeight(),
                            ) { choose(name) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionTile(
    name: String?, compact: Boolean, active: Boolean, removable: Boolean,
    enabled: Boolean, modifier: Modifier, click: () -> Unit,
) {
    val shape = RoundedCornerShape(13.dp)
    val fill by animateColorAsState(
        if (active) colors.primaryContainer else colors.surfaceVariant, tween(160), label = "actionFill",
    )
    val interaction = when {
        name == null -> Modifier.clickable(enabled, role = Role.Button, onClick = click)
        removable -> Modifier.semantics { contentDescription = "删除动作 $name" }
            .clickable(enabled, role = Role.Button, onClick = click)
        else -> Modifier.selectable(selected = active, enabled = enabled, role = Role.RadioButton, onClick = click)
    }
    Box(modifier) {
        Row(
            Modifier.fillMaxSize().heightIn(min = 48.dp).clip(shape).background(fill)
                .border(1.dp, if (active) colors.primary else Color.Transparent, shape)
                .then(interaction).padding(horizontal = if (name != null && name.length > 4) 12.dp else 3.dp,
                    vertical = 9.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            if (name == null) {
                Mark(Symbol.ADD, colors.primary, if (compact) 14 else 16)
                Spacer(Modifier.width(if (compact) 1.dp else 3.dp))
            }
            Text(name ?: "添加动作", fontSize = if (compact) 13.sp else 14.sp, lineHeight = 19.sp,
                style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
                textAlign = TextAlign.Center, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                color = if (active || name == null) colors.primary else colors.secondary)
        }
        if (active) Box(Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 3.dp)) {
            Mark(Symbol.CHECK, colors.primary, 13)
        }
        if (removable) Box(Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-3).dp)
            .size(17.dp).background(colors.error, CircleShape), contentAlignment = Alignment.Center) {
            Box(Modifier.size(9.dp, 2.dp).background(colors.background, CircleShape))
        }
    }
}
