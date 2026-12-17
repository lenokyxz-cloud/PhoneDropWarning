package app.phonedropwarning

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TrialExportTest {
    @get:Rule val folder = TemporaryFolder()
    private val store by lazy { RecordStore(folder.root) }
    private val samples = buildList {
        add(MotionSample(false, 0, -0.0f, .125f, GRAVITY.toFloat()))
        add(MotionSample(true, 1_500_000, -1.25f, .2f, Float.fromBits(0x3f000001)))
        for (i in 1..30) {
            val z = when {
                i <= 20 -> .02f
                i == 21 -> 20f
                else -> GRAVITY.toFloat()
            }
            add(MotionSample(false, i * 10_000_000L, .01f, -.03f, z))
            if (i == 7) add(MotionSample(true, 75_000_000, 3f, 0f, 0f))
        }
        // Last delivered, but the accelerometer already reached 300 ms.
        add(MotionSample(true, 290_000_000, -.11f, 1f, 1.25f))
    }

    private fun export(vararg ids: Int): List<JSONObject> {
        val out = object : ByteArrayOutputStream() {
            var flushed = false
            override fun flush() { flushed = true }
            override fun close() = error("The caller owns the stream")
        }
        exportTrials(store, ids.toList(), out)
        assertTrue(out.flushed)
        val text = out.toByteArray().decodeToString(throwOnInvalidSequence = true)
        assertTrue(text.endsWith('\n'))
        val lines = text.dropLast(1).lines().map { JSONObject(it) }
        assertEquals(ids.size + 1, lines.size)
        assertTrue(lines.all { it.getInt("version") == 1 })
        assertEquals("complete", lines.last().getString("type"))
        assertEquals(ids.size, lines.last().getInt("count"))
        return lines.dropLast(1).onEachIndexed { i, trial ->
            assertEquals("trial", trial.getString("type"))
            assertEquals(i + 1, trial.getInt("sequence"))
            assertEquals(setOf("type", "version", "sequence", "source", "alarm", "plan", "outcome",
                "recordedVersion", "replayVersion", "filteredSwing", "fromNs", "toNs", "metrics",
                "replay", "samples"), trial.keys().asSequence().toSet())
            val replayVersion = trial.getJSONObject("replayVersion")
            assertEquals(BuildConfig.VERSION_NAME, replayVersion.getString("name"))
            assertEquals(BuildConfig.VERSION_CODE, replayVersion.getInt("code"))
        }
    }

    @Test fun exportKeepsCaptureAndReplayBuildsDistinctAcrossEditsAndUpgrades() {
        val capture = AppVersion("0.3.2-preview", 4)
        val ids = listOf(null, AlarmInfo(260_000_000, Sensitivity.BALANCED)).map { alarm ->
            val id = store.save(samples, TrialTags(alarm = alarm, recordedVersion = capture))
            store.updateTags(id, store.tags(id).copy(plan = TrialPlan(), fromNs = 10_000_000))
            id
        }
        val legacy = store.save(samples)
        store.updateTags(legacy, store.tags(legacy).copy(outcome = Outcome.NO_DROP))
        val rows = export(ids[0], ids[1], legacy)
        for (row in rows.take(2)) {
            val version = row.getJSONObject("recordedVersion")
            assertEquals(capture.name, version.getString("name"))
            assertEquals(capture.code, version.getInt("code"))
        }
        assertTrue(rows.last().isNull("recordedVersion"))
    }

    @Test fun filteredCandidateAndLaterHitHaveSeparateEvidence() {
        val swing = buildList {
            for (i in 0..21) {
                val g = if (i <= 8) .1 else if (i <= 20) .4 else 1.0
                add(MotionSample(false, i * 10_000_000L, 0f, 0f, (g * GRAVITY).toFloat()))
                if (i == 3) add(MotionSample(true, 35_000_000L, 3f, 0f, 0f))
            }
        }
        val later = samples.map { MotionSample(it.gyro, it.ns + 300_000_000L, it.x, it.y, it.z) }
        val id = store.save(swing + later, TrialTags(recordedVersion = AppVersion.current))
        val row = export(id).single()
        val filtered = row.getJSONObject("filteredSwing")
        assertTrue(filtered.isNull("SENSITIVE"))
        val skipped = filtered.getJSONObject("BALANCED")
        assertEquals(.4, skipped.getDouble("deepRatio"), 1e-9)
        assertEquals(210_000_000L, skipped.getLong("supportNs"))
        assertTrue(skipped.getBoolean("rotated"))
        val hit = row.getJSONObject("replay").getJSONObject("BALANCED")
        assertEquals(1.0, hit.getDouble("deepRatio"), 1e-9)
        assertEquals(560_000_000L, hit.getLong("triggerNs"))
        store.updateTags(id, store.tags(id).copy(fromNs = 300_000_000L))
        assertTrue(export(id).single().getJSONObject("filteredSwing").isNull("BALANCED"))
    }

    @Test fun completeWaveformAndReplayOfOnlyTheSelectedInterval() {
        val plan = TrialPlan("口袋滑落", "松雪", 31, expected = true, seconds = 10)
        val tags = TrialTags(plan, Outcome.DROP, fromNs = 10_000_000, toNs = 270_000_000)
        val row = export(store.save(samples, tags)).single()
        assertEquals("manual", row.getString("source"))
        assertTrue(row.isNull("alarm"))
        assertEquals("DROP", row.getString("outcome"))
        assertEquals(tags.fromNs, row.getLong("fromNs"))
        assertEquals(tags.toNs, row.getLong("toNs"))
        val exportedPlan = row.getJSONObject("plan")
        assertEquals("口袋滑落", exportedPlan.getString("action"))
        assertEquals("松雪", exportedPlan.getString("surface"))
        assertEquals(31, exportedPlan.getInt("heightCm"))
        assertTrue(exportedPlan.getBoolean("expected"))
        assertEquals(10, exportedPlan.getInt("seconds"))
        val frames = row.getJSONArray("samples")
        assertEquals(samples.size, frames.length())
        samples.forEachIndexed { i, sample ->
            val frame = frames.getJSONArray(i)
            assertEquals(5, frame.length())
            assertEquals(if (sample.gyro) "gyro" else "accel", frame.getString(0))
            assertEquals(sample.ns, frame.getLong(1))
            listOf(sample.x, sample.y, sample.z).forEachIndexed { j, value ->
                assertEquals(value.toRawBits(), frame.getDouble(2 + j).toFloat().toRawBits())
            }
        }
        val metrics = row.getJSONObject("metrics")
        assertTrue(metrics.getBoolean("usable"))
        assertEquals(100.0, metrics.getDouble("accelerationHz"), 1e-6)
        assertTrue(metrics.has("rotationHz") && metrics.isNull("rotationHz"))
        assertEquals(3.0, metrics.getDouble("peakRadPerSec"), 1e-6)
        for (level in Sensitivity.entries) {
            val evidence = row.getJSONObject("replay").getJSONObject(level.name)
            assertEquals(10_000_000L, evidence.getLong("startNs"))
            assertEquals(190_000_000L, evidence.getLong("lowDurationNs"))
            assertEquals(210_000_000L, evidence.getLong("supportNs"))
            assertEquals(260_000_000L, evidence.getLong("triggerNs"))
            assertTrue(evidence.getDouble("deficitMs") >= evidence.getDouble("requiredMs"))
            assertTrue(evidence.getBoolean("rotated"))
            assertTrue(evidence.getBoolean("impact"))
            assertFalse(evidence.getBoolean("settled"))
        }
    }

    @Test fun originalAlarmSurvivesAReplayRangeWithNoHits() {
        val tags = TrialTags(TrialPlan("未分类", "未分类", 0), Outcome.NO_DROP, toNs = 70_000_000,
            alarm = AlarmInfo(260_000_000, Sensitivity.SENSITIVE))
        val row = export(store.save(samples, tags)).single()
        assertEquals("alarm", row.getString("source"))
        assertEquals("NO_DROP", row.getString("outcome"))
        val alarm = row.getJSONObject("alarm")
        assertEquals(260_000_000L, alarm.getLong("triggerNs"))
        assertEquals("SENSITIVE", alarm.getString("level"))
        val plan = row.getJSONObject("plan")
        assertTrue(plan.isNull("action") && plan.isNull("surface"))
        assertFalse(plan.has("seconds") || plan.has("expected"))
        val replay = row.getJSONObject("replay")
        assertTrue(Sensitivity.entries.all { replay.has(it.name) && replay.isNull(it.name) })
        val earlier = LibraryItem(1, tags, listOf(false, false, false))
        assertTrue(earlier.hasFalseAlarm && earlier.liveFalseAlarm)
        assertFalse(earlier.hasMiss)
        assertFalse(earlier.copy(tags = tags.copy(alarm = null)).hasFalseAlarm)
    }

    @Test fun arbitraryTextNeverLeavesTheStoreAndCodesOnlyGroupWithinOneFile() {
        val name = "测试配置甲"
        val plan = TrialPlan("直接掉落甲", "软垫乙")
        store.putPlan(name, plan)
        val a = store.save(samples, TrialTags(plan))
        val b = store.save(samples, TrialTags(plan.copy(surface = plan.action)))
        val c = store.save(samples, TrialTags(plan.copy(action = "软垫")))
        val rows = export(b, a, c)
        val text = rows.joinToString()
        for (label in listOf(name, plan.action, plan.surface, "软垫")) assertFalse(label in text)
        val plans = rows.map { it.getJSONObject("plan") }
        val action = plans[0].getLong("action")
        assertTrue(action in 1L..9_007_199_254_740_991L)
        assertEquals(action, plans[1].getLong("action"))
        assertNotEquals(action, plans[0].getLong("surface"))
        assertNotEquals(action, plans[2].getLong("action"))
        assertEquals(plans[1].getLong("surface"), plans[2].getLong("surface"))
        assertNotEquals(action, export(a).single().getJSONObject("plan").getLong("action"))
    }

    @Test fun legacyEndUsesTheLatestSampleAcrossBothSensors() {
        val row = export(store.save(samples)).single()
        assertTrue(row.isNull("plan"))
        assertEquals("manual", row.getString("source"))
        assertEquals("UNKNOWN", row.getString("outcome"))
        assertEquals(0L, row.getLong("fromNs"))
        assertEquals(300_000_000L, row.getLong("toNs"))
        assertTrue(export().isEmpty())
    }

    @Test fun checksumAndStreamErrorsArePropagated() {
        val good = store.save(samples, TrialTags())
        val damaged = store.save(samples, TrialTags())
        val file = File(folder.root, damaged.toString())
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)
        val partial = ByteArrayOutputStream()
        assertThrows(IOException::class.java) { exportTrials(store, listOf(good, damaged), partial) }
        assertFalse("complete" in partial.toString("UTF-8"))
        val failing = object : OutputStream() {
            override fun write(b: Int) { throw IOException("write") }
        }
        assertThrows(IOException::class.java) { exportTrials(store, listOf(good), failing) }
        val noFlush = object : ByteArrayOutputStream() {
            override fun flush() { throw IOException("flush") }
        }
        assertThrows(IOException::class.java) { exportTrials(store, listOf(good), noFlush) }
    }
}
