package app.phonedropwarning

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ActionLabelsTest {
    @get:Rule val folder = TemporaryFolder()
    private val records by lazy { RecordStore(folder.root.resolve("trials")) }
    private val samples = listOf(MotionSample(false, 100L, 0f, 0f, 9.8f))
    private val defaults = listOf("手中滑落", "口袋滑落", "放入口袋")
    private val file get() = folder.root.resolve("action-labels")
    private fun read() = ActionLabelStore(folder.root).load(records, records.plans().values)
    private fun save(labels: ActionLabels) = ActionLabelStore(folder.root).save(labels)

    private fun writePda1(vararg names: String) {
        val crc = CRC32()
        DataOutputStream(CheckedOutputStream(file.outputStream(), crc)).use { out ->
            out.writeInt(0x50444101)
            out.writeInt(names.size)
            names.forEach(out::writeUTF)
            out.writeInt(crc.value.toInt())
        }
    }

    @Test fun newListsHaveOnlyTwoFixedAndThreeRemovableActions() {
        assertEquals(listOf("直接掉落", "自由挥舞"), fixedActions)
        assertEquals(defaults, ActionLabels().names)
        assertEquals(defaults, read().names)
        val ordered = read().add(" 换手 ").add("举起").add("换手").add("手中滑落")
        assertEquals(defaults + listOf("换手", "举起"), ordered.names)
        for (label in fixedActions) {
            assertEquals(ordered, ordered.add(label))
            assertEquals(ordered, ordered.remove(label))
            assertThrows(IOException::class.java) { save(ActionLabels(listOf(label))) }
        }
        save(ordered.remove("口袋滑落").add("口袋滑落"))
        assertEquals(listOf("手中滑落", "放入口袋", "换手", "举起", "口袋滑落"), read().names)
        save(ActionLabels(emptyList()))
        assertTrue(read().names.isEmpty())
    }

    @Test fun firstLoadCollectsDistinctOldNamesAndNeverResurrectsDeletedOnes() {
        val plan = TrialPlan("拉上拉链")
        val alarm = TrialTags(plan, alarm = AlarmInfo(100L, Sensitivity.BALANCED))
        val id = records.save(samples, alarm)
        records.save(samples, TrialTags(plan))
        records.save(samples, TrialTags(TrialPlan("未分类")))
        records.save(samples, TrialTags(TrialPlan("跑步")))
        records.save(samples)
        records.putPlan("测试配置", plan)
        records.putPlan("第二套", TrialPlan("抬起手臂"))
        folder.root.resolve("trials/6").writeBytes(byteArrayOf(0x01))
        val labels = read()
        assertEquals(defaults + listOf("跑步", "拉上拉链", "抬起手臂"), labels.names)
        val history = folder.root.resolve("trials/$id").readBytes()
        val plans = folder.root.resolve("trials/plans").readBytes()
        save(labels.names.fold(labels) { previous, name -> previous.remove(name) })
        assertTrue(read().names.isEmpty())
        assertEquals(alarm, records.tags(id))
        assertArrayEquals(history, folder.root.resolve("trials/$id").readBytes())
        assertArrayEquals(plans, folder.root.resolve("trials/plans").readBytes())
        records.save(samples, TrialTags(plan))
        assertTrue(read().names.isEmpty())
        save(read().add("拉上拉链"))
        assertEquals(listOf("拉上拉链"), read().names)
    }

    @Test fun pda1KeepsCustomAndUsedPresetsButHonorsPriorDeletions() {
        // 0.3.2 implicitly provided the three new defaults. It also stored five
        // optional presets unless deleted. Here the user removed "跑步".
        writePda1("换手", "抬手看表", "自由挥舞", "贴衣滑落", "翻滚掉落", "快速挥舞", "跳跃")
        val id = records.save(samples, TrialTags(TrialPlan("换手")))
        records.save(samples, TrialTags(TrialPlan("坐起滑落")))
        records.save(samples, TrialTags(TrialPlan("贴衣滑落")))
        records.save(samples, TrialTags(TrialPlan("跑步")))
        records.save(samples, TrialTags(TrialPlan("已删除的自定义动作")))
        records.putPlan("方案甲", TrialPlan("跳跃"))
        records.putPlan("方案乙", TrialPlan("小臂放下"))
        records.putPlan("方案丙", TrialPlan("已删除的方案动作"))
        val history = folder.root.resolve("trials/$id").readBytes()
        val plans = folder.root.resolve("trials/plans").readBytes()
        val migrated = read()
        assertEquals(defaults + listOf("换手", "抬手看表", "贴衣滑落", "坐起滑落", "跳跃", "小臂放下"), migrated.names)
        assertEquals(0x50444102, DataInputStream(file.inputStream()).use { it.readInt() })
        assertArrayEquals(history, folder.root.resolve("trials/$id").readBytes())
        assertArrayEquals(plans, folder.root.resolve("trials/plans").readBytes())
        save(migrated.remove("换手").remove("跳跃").remove("手中滑落"))
        records.putPlan("方案丁", TrialPlan("手中滑落"))
        assertEquals(defaults.drop(1) + listOf("抬手看表", "贴衣滑落", "坐起滑落", "小臂放下"), read().names)
    }

    @Test fun pda1WithNoMutableLabelsIsDifferentFromNoFile() {
        records.save(samples, TrialTags(TrialPlan("自定义甲")))
        records.putPlan("方案", TrialPlan("快速挥舞"))
        writePda1()
        assertEquals(defaults, read().names)
        save(ActionLabels(emptyList()))
        assertTrue(read().names.isEmpty())
    }

    @Test fun pda1WithOnlyUnusedPresetsDoesNotCrowdTheNewList() {
        writePda1("贴衣滑落", "翻滚掉落", "快速挥舞", "跑步", "跳跃")
        assertEquals(defaults, read().names)
    }

    @Test fun independentListSurvivesRecordDeletionAndDoesNotChangeTheExportWhitelist() {
        val name = "端起水杯"
        val added = read().add(" $name ").add(name)
        save(added)
        assertEquals(defaults + name, read().names)
        assertFalse(name in allActions)
        assertEquals(setOf("直接掉落", "口袋滑落", "手中滑落", "坐起滑落", "贴衣滑落", "翻滚掉落"), dropActions.toSet())
        assertEquals(setOf("自由挥舞", "上下挥舞", "放入口袋", "小臂放下", "正常起身", "快速挥舞", "跑步", "跳跃"),
            noLandingActions.toSet())
        assertEquals((dropActions + noLandingActions + "主动轻放").toSet(), allActions.toSet())
        val plan = TrialPlan(name)
        records.save(samples, TrialTags(plan))
        records.putPlan("实验", plan)
        records.deleteAll()
        records.deletePlan("实验")
        assertEquals(added, read())
        save(read().remove(name))
        assertEquals(defaults, read().names)
    }

    @Test fun invalidLabelsAndCorruptDataCannotOverwriteTheListOrRepeatMigration() {
        val initial = read()
        for (label in listOf("", "  ", " 未分类 ", "甲\n乙", "甲\u2029乙", "字".repeat(25))) {
            assertEquals(initial, initial.add(label))
        }
        val valid = initial.add("字".repeat(24))
        save(valid)
        assertThrows(IOException::class.java) { save(ActionLabels(listOf("未分类"))) }
        assertEquals(valid, read())
        records.save(samples, TrialTags(TrialPlan("不可自动恢复")))
        repeat(2) { format ->
            if (format == 1) writePda1("原动作")
            val bytes = file.readBytes()
            bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
            file.writeBytes(bytes)
            assertThrows(IOException::class.java) { read() }
            assertArrayEquals(bytes, file.readBytes())
        }
        save(ActionLabels())
        assertEquals(defaults, read().names)
    }
}
