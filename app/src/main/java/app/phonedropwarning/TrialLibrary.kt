package app.phonedropwarning

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private enum class Field(val title: String) { ACTION("动作"), SURFACE("环境"), HEIGHT("落差") }
private enum class ResultFilter(val title: String) { ALL("全部"), FALSE_ALARM("仅误报"), MISS("仅漏报") }

// Keep real labels distinct even if a user typed "未分类" or "全部".
private data class TagValue(val label: String?, val unreadable: Boolean) {
    val title get() = when {
        unreadable -> "无法读取"
        label == null -> "未分类"
        label in listOf("全部", "未分类", "无法读取") -> "「$label」"
        else -> label
    }
}

private fun LibraryItem.tag(field: Field): TagValue {
    val plan = tags?.plan
    val value = when (field) {
        Field.ACTION -> plan?.action
        Field.SURFACE -> plan?.surface
        Field.HEIGHT -> plan?.heightLabel
    }
    return TagValue(value, tags == null)
}

@Composable
fun TrialLibrary(lab: TestSession, export: (List<Int>) -> Unit, delete: (Set<Int>) -> Unit) {
    val ids = lab.ids
    val pending = lab.busy
    // Discard the previous list and its selection as soon as a disk operation starts.
    if (pending && !lab.choosingFile) return
    if (ids.isEmpty()) {
        Panel(Modifier.padding(top = 10.dp)) {
            Heading("暂无测试记录", Symbol.FOLDER)
            TextButton({ lab.navigate(TestStep.PLAN) }) { Text("准备一次测试") }
        }
    } else key(ids) {
        val rows by produceState<List<LibraryItem>?>(null, lab, ids) {
            value = lab.library(ids)
        }
        val loaded = rows
        if (loaded == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            Records(loaded, lab::open, export) { chosen ->
                if (!lab.busy && lab.ids == ids && chosen.isNotEmpty()) delete(chosen)
            }
        }
    }
}

@Composable
private fun Records(
    rows: List<LibraryItem>, open: (Int) -> Unit, export: (List<Int>) -> Unit, delete: (Set<Int>) -> Unit,
) {
    var confirmingExport by remember { mutableStateOf(false) }
    var filters by remember { mutableStateOf(emptyMap<Field, TagValue>()) }
    var result by remember { mutableStateOf(ResultFilter.ALL) }
    var editing by remember { mutableStateOf<Field?>(null) }
    var selected by remember { mutableStateOf<Set<Int>?>(null) }
    val selection = selected
    BackHandler(selection != null) { selected = null }
    val filtered = filters.isNotEmpty() || result != ResultFilter.ALL
    val visible = remember(rows, filters, result) {
        rows.filter { row ->
            filters.all { (field, value) -> row.tag(field) == value } && when (result) {
                ResultFilter.ALL -> true
                ResultFilter.FALSE_ALARM -> row.hasFalseAlarm
                ResultFilter.MISS -> row.hasMiss
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (selection == null) {
                Text(if (filtered) "筛出 " + visible.size + " / " + rows.size + " 条" else "共 " + rows.size + " 条",
                    Modifier.weight(1f), color = colors.secondary, fontSize = 13.sp)
                TextButton({ confirmingExport = true }, enabled = visible.isNotEmpty()) { Text("导出") }
                if (filtered) TextButton({
                    filters = emptyMap()
                    result = ResultFilter.ALL
                }) { Text("重置筛选") }
                else TextButton({ delete(rows.map { it.id }.toSet()) }) { Text("全部删除", color = colors.error) }
                TextButton({ selected = emptySet() }, enabled = visible.isNotEmpty()) { Text("多选") }
            } else {
                Text("已选 " + selection.size, Modifier.weight(1f), fontSize = 14.sp)
                val all = selection.size == visible.size
                TextButton({ selected = if (all) emptySet() else visible.map { it.id }.toSet() }) {
                    Text(if (all) "清空选择" else "全选")
                }
                TextButton({ confirmingExport = true }, enabled = selection.isNotEmpty()) { Text("导出") }
                TextButton({ delete(selection) }, enabled = selection.isNotEmpty(),
                    colors = ButtonDefaults.textButtonColors(contentColor = colors.error)) { Text("删除选中") }
                TextButton({ selected = null }) { Text("取消") }
            }
        }
        LazyColumn(
            state = remember(filters, result) { LazyListState() },
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 14.dp),
        ) {
            if (selection == null) item(key = "filters") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (field in Field.entries) {
                            val active = filters[field]
                            Surface(onClick = { editing = field }, modifier = Modifier.weight(1f),
                                color = if (active == null) colors.surface else colors.primaryContainer,
                                shape = RoundedCornerShape(14.dp)) {
                                Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text(active?.title ?: field.title, Modifier.weight(1f), maxLines = 1,
                                        overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                                        color = if (active == null) colors.onSurface else colors.primary)
                                    Box(Modifier.rotate(90f)) { Mark(Symbol.NEXT, colors.secondary, 15) }
                                }
                            }
                        }
                    }
                    Choices(ResultFilter.entries.map { it.title }, result.ordinal) { result = ResultFilter.entries[it] }
                    Hint("筛选包含实测误报和任一档的回放误报、漏报。")
                }
            }
            if (visible.isEmpty()) item {
                Panel { Heading("没有符合条件的记录", Symbol.FOLDER) }
            }
            items(visible, key = { it.id }) { item ->
                val id = item.id
                val checked = selection?.contains(id)
                RecordRow(item, checked, activate = {
                    if (selection == null) open(id)
                    else selected = if (id in selection) selection - id else selection + id
                }, remove = { delete(setOf(id)) })
            }
        }
    }
    if (confirmingExport) {
        val requested = if (selection == null) visible else visible.filter { it.id in selection }
        val valid = requested.filter { it.tags != null }.map { it.id }
        val skipped = requested.size - valid.size
        val scope = if (selection != null) "选中" else if (filtered) "筛选出的" else "全部"
        AlertDialog(onDismissRequest = { confirmingExport = false },
            title = { Text("导出测试数据") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("将$scope ${requested.size} 条记录另存为一个 JSONL 文件。")
                    if (skipped > 0) Hint("其中 $skipped 条无法读取，将跳过。", Peach)
                    Hint("包括完整波形、相对时间、标签、实况、录制和回放版本、三档判定依据。自填文字会替换成文件内的临时编号。")
                    Hint("波形可能反映个人动作。请选择本机文件夹，避免云同步。文件未加密，删除原记录不会删除副本。")
                }
            },
            confirmButton = { TextButton({
                confirmingExport = false
                export(valid)
            }, enabled = valid.isNotEmpty()) { Text("另存 ${valid.size} 条") } },
            dismissButton = { TextButton({ confirmingExport = false }) { Text("取消") } })
    }
    editing?.let { field ->
        val values = remember(rows, field) {
            val sorted = if (field == Field.HEIGHT) rows.sortedBy { it.tags?.plan?.height } else rows
            sorted.map { it.tag(field) }.distinct()
        }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("按" + field.title + "筛选") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp)) {
                    items(listOf(null) + values) { value ->
                        val chosen = value == filters[field]
                        Row(Modifier.fillMaxWidth().semantics { this.selected = chosen }.clickable {
                            filters = if (value == null) filters - field else filters + (field to value)
                            editing = null
                        }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(value?.title ?: "全部", Modifier.weight(1f), maxLines = 2,
                                overflow = TextOverflow.Ellipsis, color = if (chosen) colors.primary else colors.onSurface)
                            if (chosen) Mark(Symbol.CHECK, colors.primary)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ editing = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun RecordRow(item: LibraryItem, checked: Boolean?, activate: () -> Unit, remove: () -> Unit) {
    val id = item.id
    val plan = item.tags?.plan
    val outcome = when (item.tags?.outcome) {
        null -> "无法读取 · 可重试或删除"
        Outcome.UNKNOWN -> "待确认"
        Outcome.INVALID -> "无效样本"
        Outcome.DROP -> "确实掉落"
        Outcome.NO_DROP -> "没有掉落"
    }
    val comparison = when {
        item.liveFalseAlarm -> "实测误报" + (item.matches?.let { levels ->
            " · 回放 ${levels.count { it }} 档触发"
        } ?: "")
        item.hasFalseAlarm -> "误报 " + item.matches.orEmpty().count { it } + " 档"
        item.hasMiss -> "漏报 " + item.matches.orEmpty().count { !it } + " 档"
        item.matches != null -> "三档正确"
        item.tags?.outcome == Outcome.DROP || item.tags?.outcome == Outcome.NO_DROP -> "样本不足"
        else -> null
    }
    val interaction = if (checked == null) {
        Modifier.semantics { contentDescription = "打开记录 $id" }.clickable(role = Role.Button, onClick = activate)
    } else {
        Modifier.semantics { contentDescription = "选择记录 $id" }
            .toggleable(checked, role = Role.Checkbox) { activate() }
    }
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(17.dp),
        color = if (checked == true) colors.primaryContainer else colors.surface,
        border = BorderStroke(1.dp, if (checked == true) colors.primary else colors.outlineVariant)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).then(interaction).padding(start = 14.dp, top = 13.dp, bottom = 13.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (checked != null) Checkbox(checked, onCheckedChange = null)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Hint("#$id", colors.primary)
                        Text((if (item.tags?.alarm != null) "报警 · " else "") +
                            (plan?.action ?: if (item.tags == null) "测试记录" else "未分类"),
                            Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                        item.tags?.let { tags ->
                            Hint(tags.recordedVersion?.let { "v${it.name}" } ?: "版本未知")
                        }
                    }
                    if (plan != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Hint(plan.heightLabel + "  ·  ")
                            Text(plan.surface, Modifier.weight(1f), color = colors.secondary, fontSize = 13.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Hint(outcome, if (item.tags == null) colors.error else colors.secondary)
                        if (comparison != null) Hint(comparison,
                            if (item.hasMiss || item.hasFalseAlarm) colors.error else colors.primary)
                    }
                }
                if (checked == null) Mark(Symbol.NEXT, colors.secondary, 15)
            }
            if (checked == null) {
                IconButton(remove, Modifier.semantics { contentDescription = "删除记录 $id" }) {
                    Mark(Symbol.TRASH, colors.error)
                }
            }
        }
    }
}
