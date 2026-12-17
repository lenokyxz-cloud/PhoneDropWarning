package app.phonedropwarning

import android.util.JsonWriter
import java.io.IOException
import java.io.OutputStream
import java.io.Writer
import java.security.SecureRandom

/** Run on the store's serial IO dispatcher. The caller owns the destination stream. */
internal fun exportTrials(store: RecordStore, ids: List<Int>, output: OutputStream) {
    val text = output.bufferedWriter(Charsets.UTF_8)
    val labels = ExportLabels()
    ids.forEachIndexed { index, id ->
        val tags = store.tags(id)
        val samples = store.read(id)
        // Legacy recordings have the old 15 s timeout as their default end. The final
        // delivered event can precede the other sensor's final timestamp.
        val end = minOf(tags.toNs, samples.maxOf { it.ns })
        if (tags.fromNs > end) throw IOException("记录选区超出波形范围")
        val analysis = analyzeTrial(samples, tags.fromNs, end)
        text.line("trial") {
            name("sequence").value(index + 1L)
            name("recordedVersion")
            appVersion(tags.recordedVersion)
            name("replayVersion")
            appVersion(AppVersion.current)
            name("source").value(if (tags.alarm == null) "manual" else "alarm")
            name("alarm")
            val alarm = tags.alarm
            if (alarm == null) nullValue() else {
                beginObject()
                name("triggerNs").value(alarm.triggerNs)
                name("level").value(alarm.level.name)
                endObject()
            }
            name("plan")
            val plan = tags.plan
            if (plan == null) nullValue() else {
                beginObject()
                labels.write(this, "action", plan.action, allActions)
                labels.write(this, "surface", plan.surface, allSurfaces)
                name("heightCm").value(plan.height.toLong())
                if (alarm == null) {
                    name("expected").value(plan.expected)
                    name("seconds").value(plan.seconds.toLong())
                }
                endObject()
            }
            name("outcome").value(tags.outcome.name)
            name("fromNs").value(tags.fromNs)
            name("toNs").value(end)
            metrics(analysis)
            name("replay").beginObject()
            Sensitivity.entries.forEachIndexed { i, level ->
                name(level.name)
                evidence(analysis.evidence[i])
            }
            endObject()
            name("filteredSwing").beginObject()
            Sensitivity.entries.forEachIndexed { i, level ->
                name(level.name)
                val swing = analysis.filteredSwings[i]
                if (swing == null) nullValue() else {
                    beginObject()
                    name("startNs").value(swing.startNs)
                    name("supportNs").value(swing.supportNs)
                    name("lowDurationNs").value(swing.lowDurationNs)
                    name("deepDurationNs").value(swing.deepDurationNs)
                    name("deepRatio").value(swing.deepRatio)
                    name("rotated").value(swing.rotated)
                    endObject()
                }
            }
            endObject()
            name("samples").beginArray()
            for (sample in samples) {
                beginArray()
                value(if (sample.gyro) "gyro" else "accel")
                value(sample.ns)
                value(sample.x).value(sample.y).value(sample.z)
                endArray()
            }
            endArray()
        }
    }
    text.line("complete") { name("count").value(ids.size.toLong()) }
    text.flush()
}

// Each line is a separate strict JSON document. Closing a JsonWriter would close the shared stream.
private inline fun Writer.line(type: String, body: JsonWriter.() -> Unit) {
    val json = JsonWriter(this)
    json.beginObject()
    json.name("type").value(type)
    json.name("version").value(1L)
    json.body()
    json.endObject()
    write("\n")
}

private class ExportLabels {
    private val random = SecureRandom()
    private val used = mutableSetOf<Long>()
    private val codes = mutableMapOf<Pair<String, String>, Long>()

    fun write(json: JsonWriter, field: String, label: String, presets: List<String>) {
        json.name(field)
        when {
            label == "未分类" -> json.nullValue()
            label in presets -> json.value(label)
            else -> json.value(codes.getOrPut(field to label) {
                // Opaque per-export codes within the exact integer range of JSON double readers.
                var code: Long
                do {
                    code = random.nextLong() ushr 11
                } while (code == 0L || !used.add(code))
                code
            })
        }
    }
}

private fun JsonWriter.appVersion(version: AppVersion?) {
    if (version == null) {
        nullValue()
        return
    }
    beginObject()
    name("name").value(version.name)
    name("code").value(version.code.toLong())
    endObject()
}

private fun JsonWriter.metrics(analysis: TrialAnalysis) {
    name("metrics").beginObject()
    name("usable").value(analysis.usable)
    name("accelerationHz").value(analysis.accelerationHz)
    name("rotationHz").value(analysis.rotationHz)
    name("minimumG").value(analysis.minimumG)
    name("peakG").value(analysis.peakG)
    name("peakRadPerSec").value(analysis.peakRadPerSec)
    name("longestLowNs").value(analysis.longestLowNs)
    name("maxDeficitMs").value(analysis.maxDeficitMs)
    name("gaps").value(analysis.gaps.toLong())
    endObject()
}

private fun JsonWriter.evidence(hit: TriggerEvidence?) {
    if (hit == null) {
        nullValue()
        return
    }
    beginObject()
    name("triggerNs").value(hit.triggerNs)
    name("startNs").value(hit.startNs)
    name("supportNs").value(hit.supportNs)
    name("lowDurationNs").value(hit.lowDurationNs)
    name("deepDurationNs").value(hit.deepDurationNs)
    name("deepRatio").value(hit.deepRatio)
    name("deficitMs").value(hit.deficitMs)
    name("requiredMs").value(hit.requiredMs)
    name("rotated").value(hit.rotated)
    name("impact").value(hit.impact)
    name("settled").value(hit.settled)
    endObject()
}
