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
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream

internal val dropActions = listOf("直接掉落", "口袋滑落", "手中滑落", "坐起滑落", "贴衣滑落", "翻滚掉落")
internal val noLandingActions = listOf("自由挥舞", "上下挥舞", "放入口袋", "小臂放下", "正常起身", "快速挥舞", "跑步", "跳跃")

// This is also the export whitelist. Never append names from storage to it.
internal val allActions = dropActions + "主动轻放" + noLandingActions
internal val fixedActions = listOf("直接掉落", "自由挥舞")
private val initialNames = listOf("手中滑落", "口袋滑落", "放入口袋")

internal fun validActionLabel(label: String): Boolean =
    label.length in 1..24 && label == label.trim() && label != "未分类" &&
        label.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }

/** Only mutable choices are stored. Neither timestamps nor usage events are retained. */
internal data class ActionLabels(val names: List<String> = initialNames) {
    fun add(label: String): ActionLabels {
        val name = label.trim()
        if (!validActionLabel(name) || name in fixedActions || name in names) return this
        return ActionLabels(names + name)
    }

    fun remove(label: String) = if (label in names) ActionLabels(names - label) else this
}

/** Accessed on the same serial disk dispatcher as RecordStore. */
internal class ActionLabelStore(directory: File) {
    private val path = directory.resolve("action-labels").toPath()
    private val temp = directory.resolve(".action-labels.tmp").toPath()

    fun load(records: RecordStore, plans: Collection<TrialPlan>): ActionLabels {
        Files.deleteIfExists(temp)
        if (Files.notExists(path, NOFOLLOW_LINKS)) {
            return migrate(records, plans, null)
        }
        validate(Files.isRegularFile(path, NOFOLLOW_LINKS))
        val crc = CRC32()
        val inputStream = CheckedInputStream(Files.newInputStream(path).buffered(), crc)
        val (format, names) = DataInputStream(inputStream).use { input ->
            val version = input.readInt()
            validate(version == MAGIC || version == PDA1)
            val count = input.readInt()
            validate(count >= 0 && count * 3L <= Files.size(path) - 12)
            val labels = linkedSetOf<String>()
            repeat(count) {
                val label = input.readUTF()
                validate(validActionLabel(label) && labels.add(label))
                validate(version == PDA1 || label !in fixedActions)
            }
            val expected = crc.value.toInt()
            validate(input.readInt() == expected && input.read() == -1)
            version to labels
        }
        // Close and verify the old file before replacing it. PDA2 is authoritative even when empty.
        return if (format == PDA1) migrate(records, plans, names) else ActionLabels(names.toList())
    }

    private fun migrate(
        records: RecordStore, plans: Collection<TrialPlan>, saved: Set<String>?,
    ): ActionLabels {
        val names = initialNames.toMutableSet()
        // PDA1 always listed enabled optional presets, even if never used. Keep all
        // explicit custom names but bring over other presets only if used.
        saved?.filterNotTo(names) { it in allActions }
        fun collect(action: String?) {
            val label = action?.trim() ?: return
            if (!validActionLabel(label) || label in fixedActions) return
            // An absent mutable name in a PDA1 file means it is no longer in the list.
            if (saved == null || label in PDA1_FIXED || label in saved) names.add(label)
        }
        for (id in records.list()) {
            try {
                collect(records.tags(id).plan?.action)
            } catch (_: IOException) {
                // A damaged recording is still deletable from the library.
            }
        }
        plans.forEach { collect(it.action) }
        return ActionLabels(names.toList()).also(::save)
    }

    // Even a list with zero entries is the durable migration marker. Removing its
    // last label must never re-import names from old recordings on the next run.
    fun save(labels: ActionLabels) {
        validate(labels.names.distinct().size == labels.names.size)
        validate(labels.names.all { validActionLabel(it) && it !in fixedActions })
        Files.createDirectories(path.parent)
        Files.deleteIfExists(temp)
        try {
            FileChannel.open(temp, CREATE_NEW, WRITE).use { channel ->
                val crc = CRC32()
                val out = DataOutputStream(CheckedOutputStream(Channels.newOutputStream(channel).buffered(), crc))
                out.writeInt(MAGIC)
                out.writeInt(labels.names.size)
                labels.names.forEach(out::writeUTF)
                out.writeInt(crc.value.toInt())
                out.flush()
                channel.force(true)
            }
            Files.move(temp, path, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun validate(ok: Boolean) {
        if (!ok) throw IOException("动作列表无效或不完整")
    }

    private companion object {
        const val MAGIC = 0x50444102
        const val PDA1 = 0x50444101
        // These were implicit in 0.3.2. All other choices were explicitly managed.
        val PDA1_FIXED = setOf(
            "直接掉落", "口袋滑落", "手中滑落", "坐起滑落", "上下挥舞",
            "放入口袋", "小臂放下", "正常起身", "主动轻放",
        )
    }
}
