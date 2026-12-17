package app.phonedropwarning

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecordStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val dir by lazy { File(temporary.root, "tests") }
    private val store by lazy { RecordStore(dir) }

    private fun sample(ns: Long, gyro: Boolean = false) =
        MotionSample(gyro, ns, -3f, 4f, 0f)

    @Test fun retainsArrivalOrderAndWritesOnlyPerStreamDeltasAndAxes() {
        val samples = listOf(
            sample(20),
            MotionSample(true, 12, 0.5f, -1.25f, 2.75f),
            sample(52),
            sample(27, true),
        )
        val id = store.save(samples)
        val file = File(dir, id.toString())
        assertEquals(4L * 21, file.length())
        DataInputStream(file.inputStream()).use { input ->
            val deltas = listOf(20L, 12L, 32L, 15L)
            for ((i, expected) in samples.withIndex()) {
                assertEquals(if (expected.gyro) 1 else 0, input.readUnsignedByte())
                assertEquals(deltas[i], input.readLong())
                assertEquals(expected.x, input.readFloat(), 0f)
                assertEquals(expected.y, input.readFloat(), 0f)
                assertEquals(expected.z, input.readFloat(), 0f)
            }
            assertEquals(-1, input.read())
        }
        val loaded = RecordStore(dir).read(id)
        assertEquals(samples.size, loaded.size)
        samples.forEachIndexed { i, expected ->
            assertEquals(expected.gyro, loaded[i].gyro)
            assertEquals(expected.ns, loaded[i].ns)
            assertEquals(expected.x, loaded[i].x, 0f)
            assertEquals(expected.y, loaded[i].y, 0f)
            assertEquals(expected.z, loaded[i].z, 0f)
        }
        assertEquals(5.0 / GRAVITY, loaded.first().value, 1e-12)
        assertEquals(5.0, loaded.last().value, 1e-12)
    }

    @Test fun allowsAccelerationOnlyAndBothLimitsInclusive() {
        val samples = List(10_000) { sample(if (it == 9_999) 15_000_000_000L else it.toLong()) }
        val loaded = store.read(store.save(samples))
        assertEquals(10_000, loaded.size)
        assertEquals(0L, loaded.first().ns)
        assertEquals(15_000_000_000L, loaded.last().ns)
        assertTrue(loaded.none { it.gyro })
    }

    @Test fun failedSavesLeavePreviousFilesIntactAndNoTemporaryCopy() {
        val original = store.save(listOf(sample(45)))
        val bad = listOf(
            emptyList(),
            List(10_001) { sample(it.toLong()) },
            listOf(sample(-1)),
            listOf(sample(15_000_000_001L)),
            listOf(sample(3), sample(1, true), sample(2)),
            listOf(sample(5, true), sample(7), sample(4, true)),
            listOf(MotionSample(false, 25, Float.NaN, 0f, 0f)),
            listOf(MotionSample(true, 25, 0f, Float.POSITIVE_INFINITY, 0f)),
        )
        bad.forEach { samples ->
            assertThrows(IOException::class.java) { store.save(samples) }
            assertEquals(listOf(original.toString()), dir.list()!!.toList())
        }
        assertEquals(45L, store.read(original).single().ns)
    }

    @Test fun newestFirstAndDeletesOnlyOwnedFiles() {
        assertTrue(store.list().isEmpty())
        val ids = (1..12).map { store.save(listOf(sample(it.toLong()))) }
        val otherFiles = listOf("0", "-1", "03", "+7", "notes.tmp", "test.dat")
            .map { File(dir, it).apply { writeText("keep") } }
        val folder = File(dir, "99").apply { mkdir() }
        val stale = File(dir, ".recording.tmp").apply { writeText("unfinished") }
        val restored = RecordStore(dir)
        assertEquals(ids.reversed(), restored.list())
        assertFalse(stale.exists())
        restored.delete(ids[2])
        assertThrows(IOException::class.java) { restored.read(ids[2]) }
        assertThrows(IOException::class.java) { restored.delete(99) }
        assertThrows(IOException::class.java) { restored.delete(-1) }
        assertEquals(4L, restored.read(ids[3]).single().ns)
        restored.deleteAll()
        assertTrue(restored.list().isEmpty())
        assertTrue(folder.isDirectory)
        otherFiles.forEach { assertEquals("keep", it.readText()) }
    }

    @Test fun damagedFramesAndOverflowAreRejectedButRemainDeletable() {
        val corruptions = listOf<RandomAccessFile.() -> Unit>(
            { setLength(0) },
            { setLength(41) },
            { setLength(21L * 10_001) },
            { writeByte(2) },
            {
                seek(1)
                writeLong(-1)
            },
            {
                seek(22)
                writeLong(Long.MAX_VALUE)
            },
            {
                seek(9)
                writeFloat(Float.NaN)
            },
        )
        for (corrupt in corruptions) {
            val id = store.save(listOf(sample(1), sample(2)))
            RandomAccessFile(File(dir, id.toString()), "rw").use { it.corrupt() }
            assertThrows(IOException::class.java) { store.read(id) }
            store.delete(id)
        }
        assertTrue(store.list().isEmpty())
    }

    @Test fun storageErrorsDoNotReportFalseSuccessOrReplaceAnotherEntry() {
        dir.writeText("keep")
        assertThrows(IOException::class.java) { store.list() }
        assertThrows(IOException::class.java) { store.save(listOf(sample(0))) }
        assertThrows(IOException::class.java) { store.deleteAll() }
        assertEquals("keep", dir.readText())
        val occupiedDir = temporary.newFolder()
        val unrelatedFolder = File(occupiedDir, "1").apply { mkdir() }
        assertThrows(IOException::class.java) { RecordStore(occupiedDir).save(listOf(sample(0))) }
        assertTrue(unrelatedFolder.isDirectory)
    }

    private fun assertFrames(expected: List<MotionSample>, actual: List<MotionSample>) {
        assertEquals(expected.size, actual.size)
        expected.forEachIndexed { index, a ->
            val b = actual[index]
            assertEquals(a.gyro, b.gyro)
            assertEquals(a.ns, b.ns)
            assertEquals(a.x.toRawBits(), b.x.toRawBits())
            assertEquals(a.y.toRawBits(), b.y.toRawBits())
            assertEquals(a.z.toRawBits(), b.z.toRawBits())
        }
    }

    @Test fun legacyFilesStayUntouchedUntilTheUserAddsTags() {
        val frames = listOf(sample(3, true), sample(0), sample(72), sample(51, true))
        val id = store.save(frames)
        val file = File(dir, id.toString())
        val original = file.readBytes()
        assertEquals(TrialTags(), store.tags(id))
        assertFrames(frames, store.read(id))
        assertArrayEquals(original, file.readBytes())

        val tags = TrialTags(TrialPlan(height = 0, seconds = 5), Outcome.DROP, 3L, 51L)
        store.updateTags(id, tags)
        val reopened = RecordStore(dir)
        assertEquals(tags, reopened.tags(id))
        assertFrames(frames, reopened.read(id))
        assertEquals(listOf(id.toString()), dir.list()!!.toList())
        reopened.delete(id)
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test fun captureBuildIsImmutableForManualAlarmAndUnversionedRecords() {
        val frames = listOf(sample(0), sample(12, true), sample(25))
        val old = AppVersion("0.3.2", 5)
        val current = AppVersion.current
        assertEquals(BuildConfig.VERSION_NAME, current.name)
        assertEquals(BuildConfig.VERSION_CODE, current.code)
        for (version in listOf(null, old, AppVersion("0.3.2-test", 10))) {
            for (alarm in listOf(null, AlarmInfo(25, Sensitivity.BALANCED))) {
                val tags = TrialTags(TrialPlan(), alarm = alarm, recordedVersion = version)
                val id = store.save(frames, tags)
                val reopened = RecordStore(dir)
                assertEquals(tags, reopened.tags(id))
                val edit = tags.copy(plan = TrialPlan("上下挥舞"), outcome = Outcome.NO_DROP, fromNs = 12, toNs = 25)
                reopened.updateTags(id, edit)
                val changed = edit.copy(recordedVersion = if (version == null) current else null)
                assertThrows(IOException::class.java) { reopened.updateTags(id, changed) }
                assertEquals(edit, RecordStore(dir).tags(id))
                assertFrames(frames, reopened.read(id))
            }
        }
    }

    @Test fun versionHeaderIsBoundedAndCoveredByTheChecksum() {
        val frames = listOf(sample(0))
        val plan = TrialPlan("山".repeat(24), "雪".repeat(24))
        val tags = TrialTags(plan, alarm = AlarmInfo(0, Sensitivity.SENSITIVE),
            recordedVersion = AppVersion("1".repeat(48), 5))
        val id = store.save(frames, tags)
        assertEquals(tags, store.tags(id))
        RandomAccessFile(File(dir, id.toString()), "rw").use {
            it.seek(6) // magic + UTF length
            it.writeByte('2'.code)
        }
        assertThrows(IOException::class.java) { store.tags(id) }
        for (invalid in listOf(AppVersion("1".repeat(49), 1), AppVersion("1", 0), AppVersion("1\n", 1))) {
            assertThrows(IOException::class.java) { store.save(frames, tags.copy(recordedVersion = invalid)) }
        }
        assertEquals(listOf(id), store.list())
    }

    @Test fun taggedRecordsKeepAllSamplesEvenWhenTheSelectedIntervalChanges() {
        val frames = listOf(
            MotionSample(true, 0, 0f, -0f, -1.25f),
            sample(2_000_000),
            sample(9_654_321),
            sample(8_000_000, true),
            sample(15_000_000_000L),
        )
        val plan = TrialPlan("正常起身", "滑雪服内袋", -1, false, 15)
        val id = store.save(frames, TrialTags(plan))
        assertEquals(TrialTags(plan), RecordStore(dir).tags(id))
        for (outcome in Outcome.entries) {
            val edited = TrialTags(plan, outcome, 2_000_000, 9_654_321)
            store.updateTags(id, edited)
            assertEquals(edited, RecordStore(dir).tags(id))
            assertFrames(frames, RecordStore(dir).read(id))
        }
        store.updateTags(id, TrialTags())
        assertEquals(TrialTags(), store.tags(id))
        assertFrames(frames, store.read(id))
        assertEquals(listOf(id.toString()), dir.list()!!.toList())
    }

    @Test fun namedPlansAreIndependentOfTestSnapshotsAndNeverBecomeFilenames() {
        val name = "../雪地测试"
        val first = TrialPlan("从手套滑落", "积雪", 10, true, 5)
        val second = TrialPlan("从外套内袋滑落", "棉被", 200, true, 10)
        assertTrue(store.plans().isEmpty())
        store.putPlan(name, first)
        val id = store.save(listOf(sample(5)), TrialTags(first))
        store.putPlan("备用", first)
        store.putPlan(name, second)
        assertEquals(mapOf(name to second, "备用" to first), RecordStore(dir).plans())
        assertEquals(TrialTags(first), store.tags(id))
        store.deletePlan("备用")
        assertEquals(listOf(id), store.list())
        store.deleteAll()
        assertTrue(store.list().isEmpty())
        assertEquals(mapOf(name to second), RecordStore(dir).plans())
        assertEquals(listOf("plans"), dir.list()!!.toList())
        assertFalse(File(temporary.root, "雪地测试").exists())
        store.deletePlan(name)
        assertTrue(store.plans().isEmpty())
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test fun invalidPlansAndRangesCannotReplaceValidRecordsOrConfigurations() {
        val name = "山".repeat(24)
        val valid = TrialPlan("𠮷".repeat(12), name, 0, false, 10)
        store.putPlan(name, valid)
        val frames = listOf(sample(11))
        val id = store.save(frames, TrialTags(valid))
        val before = File(dir, id.toString()).readBytes()
        val invalidPlans = mutableListOf(
            valid.copy(height = -2), valid.copy(height = 9), valid.copy(height = 201),
            valid.copy(seconds = 0), valid.copy(seconds = 6), valid.copy(seconds = 16),
        )
        for (bad in listOf("", "　 ", "a\nb", "a\rb", "a\u2028b", name + "!", "𠮷".repeat(13))) {
            assertThrows(IOException::class.java) { store.putPlan(bad, valid) }
            invalidPlans += valid.copy(action = bad)
            invalidPlans += valid.copy(surface = bad)
        }
        invalidPlans.forEach { plan ->
            assertThrows(IOException::class.java) { store.putPlan(name, plan) }
            assertThrows(IOException::class.java) { store.updateTags(id, TrialTags(plan)) }
        }
        for (bad in listOf(TrialTags(fromNs = -1), TrialTags(fromNs = 5, toNs = 4),
            TrialTags(toNs = 15_000_000_001L), TrialTags(fromNs = Long.MAX_VALUE))) {
            assertThrows(IOException::class.java) { store.save(frames, bad) }
            assertThrows(IOException::class.java) { store.updateTags(id, bad) }
        }
        assertArrayEquals(before, File(dir, id.toString()).readBytes())
        assertFalse(File(dir, ".recording.tmp").exists())
        assertEquals(TrialTags(valid), store.tags(id))
        assertEquals(mapOf(name to valid), store.plans())
        assertEquals(listOf(id), store.list())
    }

    @Test fun checksumRejectsChangedFramesAndTagsButDeletionStillWorks() {
        val frames = listOf(sample(0), sample(114, true), sample(145))
        val tags = TrialTags(TrialPlan(), Outcome.DROP)
        val edits = listOf<RandomAccessFile.() -> Unit>(
            { setLength(length() - 21) }, // Whole frame missing.
            { setLength(length() + 1) }, // Trailing data.
            {
                seek(length() - 5)
                writeByte(1) // Change the finite z value without breaking the frame shape.
            },
            {
                seek(length() - 4 - frames.size * 21 - 4 - 16 - 1)
                writeByte(Outcome.NO_DROP.ordinal)
            },
        )
        for (edit in edits) {
            val id = store.save(frames, tags)
            RandomAccessFile(File(dir, id.toString()), "rw").use { it.edit() }
            assertThrows(IOException::class.java) { store.read(id) }
            assertThrows(IOException::class.java) { store.tags(id) }
            assertThrows(IOException::class.java) { store.updateTags(id, TrialTags()) }
            assertEquals(listOf(id), store.list())
            store.delete(id)
        }
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test fun failedAtomicUpdateDoesNotDiscardDataAndStartupRemovesAbandonedWrites() {
        val tags = TrialTags(TrialPlan(), Outcome.INVALID)
        val id = store.save(listOf(sample(1)), tags)
        store.putPlan("方案", TrialPlan())
        val pending = File(dir, ".recording.tmp")
        assertTrue(pending.mkdir()) // Simulate an unavailable temporary output path.
        assertThrows(IOException::class.java) { store.updateTags(id, TrialTags()) }
        assertThrows(IOException::class.java) { store.putPlan("方案", TrialPlan(height = 50)) }
        assertTrue(pending.delete())
        pending.writeText("unfinished")
        val restarted = RecordStore(dir)
        assertEquals(tags, restarted.tags(id))
        assertFalse(pending.exists())
        assertEquals(mapOf("方案" to TrialPlan()), restarted.plans())
    }
}
