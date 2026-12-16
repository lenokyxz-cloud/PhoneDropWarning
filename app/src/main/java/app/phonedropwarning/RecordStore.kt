package app.phonedropwarning

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE

class MotionSample(val gyro: Boolean, val ns: Long, val x: Float, val y: Float, val z: Float) {
    val value: Double get() = magnitude(x, y, z) / (if (gyro) 1.0 else GRAVITY)
}

/**
 * One file per completed test, accessed serially in a dedicated no-backup directory.
 * Each frame is just the stream selector, that stream's time delta, and three axes.
 * Both delta counters start at the same zero. Never reorder events across streams.
 */
class RecordStore(private val dir: File) {
    private val pending = File(dir, ".recording.tmp").toPath()

    fun list(): List<Int> {
        if (Files.notExists(dir.toPath(), NOFOLLOW_LINKS)) return emptyList()
        prepare()
        val files = dir.listFiles() ?: throw IOException("无法列出测试记录")
        return files.mapNotNull { file ->
            val id = file.name.toIntOrNull() ?: return@mapNotNull null
            id.takeIf {
                it > 0 && it.toString() == file.name && Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)
            }
        }.sortedDescending()
    }

    fun save(samples: List<MotionSample>): Int {
        validate(samples.size in 1..MAX_SAMPLES)
        Files.createDirectories(dir.toPath())
        val lastId = list().firstOrNull() ?: 0
        if (lastId == Int.MAX_VALUE) throw IOException("测试编号已用完")
        val id = lastId + 1
        val destination = File(dir, id.toString()).toPath()
        if (!Files.notExists(destination, NOFOLLOW_LINKS)) throw IOException("测试编号冲突")

        val channel = FileChannel.open(pending, CREATE_NEW, WRITE)
        try {
            channel.use {
                val out = DataOutputStream(Channels.newOutputStream(it).buffered())
                val last = LongArray(2)
                for (sample in samples) {
                    val stream = if (sample.gyro) 1 else 0
                    validate(sample.ns in last[stream]..MAX_NS)
                    validate(sample.x.isFinite() && sample.y.isFinite() && sample.z.isFinite())
                    out.writeByte(stream)
                    out.writeLong(sample.ns - last[stream])
                    out.writeFloat(sample.x)
                    out.writeFloat(sample.y)
                    out.writeFloat(sample.z)
                    last[stream] = sample.ns
                }
                out.flush()
                it.force(true)
            }
            Files.move(pending, destination, ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(pending)
        }
        return id
    }

    fun read(id: Int): List<MotionSample> {
        val path = record(id)
        val size = Files.size(path)
        validate(size in 1L..MAX_SAMPLES * FRAME_BYTES && size % FRAME_BYTES == 0L)
        return DataInputStream(Files.newInputStream(path).buffered()).use { input ->
            val last = LongArray(2)
            val result = List((size / FRAME_BYTES).toInt()) {
                val stream = input.readUnsignedByte()
                validate(stream in 0..1)
                val delta = input.readLong()
                validate(delta in 0L..(MAX_NS - last[stream]))
                last[stream] += delta
                val x = input.readFloat()
                val y = input.readFloat()
                val z = input.readFloat()
                validate(x.isFinite() && y.isFinite() && z.isFinite())
                MotionSample(stream == 1, last[stream], x, y, z)
            }
            validate(input.read() == -1)
            result
        }
    }

    fun delete(id: Int) {
        Files.delete(record(id))
    }

    fun deleteAll() {
        // A damaged recording must still be deletable without parsing it.
        list().forEach { delete(it) }
    }

    private fun prepare() {
        if (!Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS)) throw IOException("测试目录不可用")
        if (Files.isRegularFile(pending, NOFOLLOW_LINKS)) Files.delete(pending)
    }

    private fun record(id: Int): java.nio.file.Path {
        prepare()
        val path = File(dir, id.toString()).toPath()
        if (id <= 0 || !Files.isRegularFile(path, NOFOLLOW_LINKS)) throw IOException("找不到测试记录")
        return path
    }

    private fun validate(valid: Boolean) {
        if (!valid) throw IOException("测试数据无效或不完整")
    }

    private companion object {
        const val MAX_SAMPLES = 10_000
        const val MAX_NS = 15_000_000_000L
        const val FRAME_BYTES = 1L + 8L + 3 * 4L
    }
}
