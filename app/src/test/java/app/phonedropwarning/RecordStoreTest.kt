package app.phonedropwarning

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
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
}
