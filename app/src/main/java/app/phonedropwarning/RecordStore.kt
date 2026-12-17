package app.phonedropwarning

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream

class MotionSample(val gyro: Boolean, val ns: Long, val x: Float, val y: Float, val z: Float) {
    val value: Double get() = magnitude(x, y, z) / (if (gyro) 1.0 else GRAVITY)
}

/**
 * One file per completed test, accessed serially in a dedicated no-backup directory.
 * Legacy files contain only frames. V2 adds a versioned header, tags, frame count
 * and a CRC32. V3 marks alarm clips with the relative trigger and live level.
 * V4 stores the capture build and an alarm flag for both recording paths.
 * Named plans are independent of the snapshots stored with recordings.
 */
class RecordStore(private val dir: File) {
    private val pending = File(dir, ".recording.tmp").toPath()
    private val planFile = File(dir, "plans").toPath()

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

    /** Preserve the legacy writer for callers that require the original frame format. */
    fun save(samples: List<MotionSample>): Int = create(samples, null)

    fun save(samples: List<MotionSample>, tags: TrialTags): Int = create(samples, tags)

    private fun create(samples: List<MotionSample>, tags: TrialTags?): Int {
        validate(samples.size in 1..MAX_SAMPLES)
        Files.createDirectories(dir.toPath())
        val lastId = list().firstOrNull() ?: 0
        if (lastId == Int.MAX_VALUE) throw IOException("测试编号已用完")
        val id = lastId + 1
        val destination = File(dir, id.toString()).toPath()
        if (!Files.notExists(destination, NOFOLLOW_LINKS)) throw IOException("测试编号冲突")
        writeRecord(destination, samples, tags)
        return id
    }

    fun read(id: Int): List<MotionSample> = load(record(id), keepSamples = true).samples

    fun tags(id: Int): TrialTags = load(record(id), keepSamples = false).tags

    fun updateTags(id: Int, tags: TrialTags) {
        val path = record(id)
        val original = load(path, keepSamples = true)
        validate(original.tags.alarm == tags.alarm)
        validate(original.tags.recordedVersion == tags.recordedVersion)
        writeRecord(path, original.samples, tags)
    }

    private fun writeRecord(path: Path, samples: List<MotionSample>, tags: TrialTags?) {
        val magic = when {
            tags == null -> null
            tags.recordedVersion != null -> VERSIONED_MAGIC
            tags.alarm != null -> ALARM_MAGIC
            else -> RECORD_MAGIC
        }
        commit(path, magic) { out ->
            if (tags != null) {
                validateRange(tags)
                tags.recordedVersion?.let { version ->
                    validateVersion(version)
                    out.writeUTF(version.name)
                    out.writeInt(version.code)
                    out.writeBoolean(tags.alarm != null)
                }
                tags.alarm?.let { alarm ->
                    validate(samples.any { !it.gyro && it.ns == alarm.triggerNs })
                    out.writeLong(alarm.triggerNs)
                    out.writeByte(alarm.level.ordinal)
                }
                out.writeBoolean(tags.plan != null)
                tags.plan?.let { writePlan(out, it) }
                out.writeByte(tags.outcome.ordinal)
                out.writeLong(tags.fromNs)
                out.writeLong(tags.toNs)
                out.writeInt(samples.size)
            }
            // Keep the original delivery order. Both delta counters start at the same zero.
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
        }
    }

    private class Recording(val tags: TrialTags, val samples: List<MotionSample>)

    private fun load(path: Path, keepSamples: Boolean): Recording {
        val size = Files.size(path)
        validate(size in 1L..MAX_SAMPLES * FRAME_BYTES + MAX_HEADER_BYTES)
        return Files.newInputStream(path).buffered().use { stream ->
            stream.mark(1)
            val first = stream.read()
            stream.reset()
            if (first in 0..1) {
                validate(size % FRAME_BYTES == 0L)
                val frames = readFrames(DataInputStream(stream), (size / FRAME_BYTES).toInt(), keepSamples)
                validate(stream.read() == -1)
                Recording(TrialTags(), frames)
            } else {
                verified(stream, RECORD_MAGIC, ALARM_MAGIC, VERSIONED_MAGIC) { input, format ->
                    val version = if (format == VERSIONED_MAGIC) {
                        AppVersion(input.readUTF(), input.readInt()).also(::validateVersion)
                    } else null
                    val isAlarm = if (version != null) readFlag(input) else format == ALARM_MAGIC
                    val alarm = if (isAlarm) {
                        val trigger = input.readLong()
                        validate(trigger in 0L..MAX_NS)
                        val level = Sensitivity.entries.getOrNull(input.readUnsignedByte())
                            ?: throw IOException("报警档位无效")
                        AlarmInfo(trigger, level)
                    } else null
                    val plan = if (readFlag(input)) readPlan(input) else null
                    val outcome = Outcome.entries.getOrNull(input.readUnsignedByte())
                        ?: throw IOException("测试结果无效")
                    val tags = TrialTags(plan, outcome, input.readLong(), input.readLong(), alarm, version)
                    validateRange(tags)
                    Recording(tags, readFrames(input, input.readInt(), keepSamples))
                }
            }
        }
    }

    private fun readFrames(input: DataInputStream, count: Int, keepSamples: Boolean): List<MotionSample> {
        validate(count in 1..MAX_SAMPLES)
        val last = LongArray(2)
        val frames = ArrayList<MotionSample>(if (keepSamples) count else 0)
        repeat(count) {
            val stream = input.readUnsignedByte()
            validate(stream in 0..1)
            val delta = input.readLong()
            validate(delta in 0L..(MAX_NS - last[stream]))
            last[stream] += delta
            val x = input.readFloat()
            val y = input.readFloat()
            val z = input.readFloat()
            validate(x.isFinite() && y.isFinite() && z.isFinite())
            if (keepSamples) frames.add(MotionSample(stream == 1, last[stream], x, y, z))
        }
        return frames
    }

    fun plans(): Map<String, TrialPlan> {
        if (Files.notExists(dir.toPath(), NOFOLLOW_LINKS)) return emptyMap()
        prepare()
        if (Files.notExists(planFile, NOFOLLOW_LINKS)) return emptyMap()
        validate(Files.isRegularFile(planFile, NOFOLLOW_LINKS))
        return Files.newInputStream(planFile).buffered().use { stream ->
            verified(stream, PLANS_MAGIC) { input, _ ->
                val count = input.readInt()
                // Three non-empty UTF strings, a short and two bytes per plan at minimum.
                validate(count > 0 && count * 13L <= Files.size(planFile) - 12L)
                val plans = linkedMapOf<String, TrialPlan>()
                repeat(count) {
                    val name = input.readUTF()
                    validateText(name)
                    validate(plans.put(name, readPlan(input)) == null)
                }
                plans
            }
        }
    }

    fun putPlan(name: String, plan: TrialPlan) {
        validateText(name)
        validatePlan(plan)
        Files.createDirectories(dir.toPath())
        savePlans(plans() + (name to plan))
    }

    fun deletePlan(name: String) {
        validateText(name)
        val current = plans()
        if (name !in current) throw IOException("找不到测试方案")
        if (current.size == 1) clearPlans() else savePlans(current - name)
    }

    // Also works after a failed checksum, without scanning or modifying any recordings.
    fun clearPlans() {
        prepare()
        validate(Files.isRegularFile(planFile, NOFOLLOW_LINKS))
        Files.delete(planFile)
    }

    private fun savePlans(plans: Map<String, TrialPlan>) {
        commit(planFile, PLANS_MAGIC) { out ->
            out.writeInt(plans.size)
            for ((name, plan) in plans) {
                out.writeUTF(name)
                writePlan(out, plan)
            }
        }
    }

    private fun writePlan(out: DataOutputStream, plan: TrialPlan) {
        validatePlan(plan)
        out.writeUTF(plan.action)
        out.writeUTF(plan.surface)
        out.writeShort(plan.height)
        out.writeBoolean(plan.expected)
        out.writeByte(plan.seconds)
    }

    private fun readPlan(input: DataInputStream) = TrialPlan(
        action = input.readUTF(),
        surface = input.readUTF(),
        height = input.readShort().toInt(),
        expected = readFlag(input),
        seconds = input.readUnsignedByte(),
    ).also(::validatePlan)

    private fun readFlag(input: DataInputStream): Boolean {
        val flag = input.readUnsignedByte()
        validate(flag in 0..1)
        return flag == 1
    }

    private fun validatePlan(plan: TrialPlan) {
        validateText(plan.action)
        validateText(plan.surface)
        validate(plan.height == -1 || plan.height == 0 || plan.height in 10..200)
        validate(plan.seconds == 5 || plan.seconds == 10 || plan.seconds == 15)
    }

    private fun validateText(text: String) {
        validate(text.length <= 24 && text.isNotBlank() &&
            text.none { it.isISOControl() || it == '\u2028' || it == '\u2029' })
    }

    private fun validateRange(tags: TrialTags) {
        validate(tags.fromNs in 0L..MAX_NS && tags.toNs in tags.fromNs..MAX_NS)
    }

    private fun validateVersion(version: AppVersion) {
        validate(version.code > 0 && VERSION_NAME.matches(version.name))
    }

    private fun commit(destination: Path, magic: Int?, write: (DataOutputStream) -> Unit) {
        val channel = FileChannel.open(pending, CREATE_NEW, WRITE)
        try {
            channel.use {
                val sink = Channels.newOutputStream(it).buffered()
                val crc = CRC32()
                val out = DataOutputStream(if (magic == null) sink else CheckedOutputStream(sink, crc))
                if (magic != null) out.writeInt(magic)
                write(out)
                if (magic != null) out.writeInt(crc.value.toInt())
                out.flush()
                it.force(true)
            }
            Files.move(pending, destination, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(pending)
        }
    }

    private fun <T> verified(
        stream: InputStream, vararg formats: Int, read: (DataInputStream, Int) -> T,
    ): T {
        val crc = CRC32()
        val input = DataInputStream(CheckedInputStream(stream, crc))
        val format = input.readInt()
        validate(format in formats)
        val result = read(input, format)
        val expected = crc.value.toInt()
        validate(input.readInt() == expected && input.read() == -1)
        return result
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

    private fun record(id: Int): Path {
        prepare()
        val path = File(dir, id.toString()).toPath()
        if (id <= 0 || !Files.isRegularFile(path, NOFOLLOW_LINKS)) throw IOException("找不到测试记录")
        return path
    }

    private fun validate(valid: Boolean) {
        if (!valid) throw IOException("测试数据无效或不完整")
    }

    private companion object {
        const val RECORD_MAGIC = 0x50445702 // PDW, format 2
        const val ALARM_MAGIC = 0x50445703 // PDW, alarm clip
        const val VERSIONED_MAGIC = 0x50445704 // PDW, capture version + optional alarm
        val VERSION_NAME = Regex("[0-9A-Za-z.+_-]{1,48}")
        const val PLANS_MAGIC = 0x50445002 // PDP, format 2
        const val MAX_SAMPLES = 10_000
        const val MAX_NS = 15_000_000_000L
        const val FRAME_BYTES = 1L + 8L + 3 * 4L
        const val MAX_HEADER_BYTES = 256L // Includes build, alarm, CRC and two 24-unit modified UTF strings.
    }
}
