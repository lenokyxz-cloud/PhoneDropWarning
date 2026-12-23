package app.phonedropwarning

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import android.graphics.Canvas
import android.graphics.Bitmap
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "zh-rCN-w393dp-h852dp-420dpi")
class ScreenTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    // The index can appear before the plans and action labels finish loading.
    // Wait for the rendered button to be enabled so clicks cannot race that IO.
    private fun enterLab() {
        ui.onNodeWithText("测试校正").performClick()
        ui.waitUntil(5000) {
            ui.onAllNodes(hasText("开始录制") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
    }

    // Only runs in this isolated JVM, with synthetic data, never inside an APK.
    private fun preview(name: String) {
        val output = System.getProperty("screen.previews") ?: return
        val image = ui.runOnIdle {
            val view = ui.activity.window.decorView
            val scale = 590f / view.width
            Bitmap.createBitmap(590, (view.height * scale).toInt(), Bitmap.Config.ARGB_8888).also {
                view.draw(Canvas(it).apply { scale(scale, scale) })
            }
        }
        val dir = File(output).apply { mkdirs() }
        dir.resolve("$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 75, it) }
    }

    @Test fun foregroundAlarmHasVisibleStopAction() {
        var acknowledged = false
        ui.runOnIdle {
            ui.activity.setContent { AlarmPage(Tone.ECHO, null) { acknowledged = true } }
        }
        ui.onNodeWithText("手机可能掉落").assertIsDisplayed()
        preview("alarm")
        ui.onNodeWithText("停止响铃").assertIsDisplayed().performClick()
        org.junit.Assert.assertTrue(acknowledged)
    }

    @Test fun homeSettingsAndControl() {
        ui.onNodeWithText("准备出发").assertIsDisplayed()
        ui.onNodeWithText("均衡").assertIsSelected()
        preview("home")
        ui.onNodeWithText("灵敏").performClick().assertIsSelected()
        ui.onNodeWithText("设置").performClick()
        ui.onNodeWithText("雪岭").assertIsSelected()
        preview("settings")
        for (style in listOf("夕照", "星夜", "纯色", "雪岭")) {
            ui.onNodeWithText(style).performScrollTo().performClick().assertIsSelected()
        }
        ui.onNodeWithText("监测").performClick()
        ui.onNodeWithText("提醒音效").performClick()
        ui.onNodeWithText("高山哨声").performClick()
        ui.onNodeWithText("完成").performClick()
        ui.onNodeWithText("高山哨声").assertExists()
        ui.onNodeWithText("灵敏").assertIsSelected()
    }

    @Test fun lockScreenSettingsOpenOnlySystemControlsForThisApp() {
        ui.onNodeWithText("设置").performClick()
        ui.onNodeWithText("通知设置").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("锁屏停响").assertIsDisplayed()
        preview("lock-settings")
        ui.onNodeWithText("通知设置").performClick()
        val settings = shadowOf(ui.activity).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, settings.action)
        assertEquals(ui.activity.packageName, settings.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        ui.onNode(hasClickAction() and hasText("全屏通知", substring = true)).performScrollTo().performClick()
        val access = shadowOf(ui.activity).nextStartedActivity
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, access.action)
        assertEquals("package:" + ui.activity.packageName, access.dataString)
    }

    @Test fun keyTestRequiresConfirmationAndExplainsHowToTestWithoutOpeningTheApp() {
        ui.onNodeWithText("设置").performClick()
        ui.onNodeWithText("测试后台停响").performScrollTo().performClick()
        ui.onNodeWithText("5 秒内锁屏或回到桌面", substring = true).assertIsDisplayed()
        ui.onNodeWithText("开始测试").assertIsDisplayed()
        ui.onNodeWithText("取消").performClick()
        assertEquals(false, MonitorService.status.value.running)
        ui.runOnIdle {
            val start = android.os.SystemClock.elapsedRealtime()
            ui.activity.setContent { MaterialTheme(SnowScheme) { KeyTestCountdown(start) {} } }
        }
        ui.onNodeWithText("现在请锁屏或回到桌面").assertIsDisplayed()
        ui.onNodeWithText("取消测试").assertIsDisplayed()
        preview("key-test")
        ui.runOnIdle { ui.activity.setContent { AlarmPage(Tone.ECHO, null, testingKeys = true) {} } }
        ui.onNodeWithText("后台停响测试").assertIsDisplayed()
        ui.onNodeWithText("停止响铃").assertIsDisplayed()
        ui.onNodeWithText("手机可能掉落").assertDoesNotExist()
    }

    @Test fun planBeforeCaptureAndCancel() {
        enterLab()
        preview("test")
        ui.onNodeWithText("自由挥舞").performClick().assertIsSelected()
        ui.onNodeWithText("不适用").assertIsSelected()
        ui.onNodeWithText("不报警").assertIsSelected()
        ui.onNodeWithText("自由挥舞  ·  无落地").assertExists()
        ui.onNodeWithText("口袋滑落").performClick()
        ui.onNodeWithText("30").assertIsSelected()
        ui.onNodeWithText("自定").performClick()
        ui.onNodeWithText("+1").performScrollTo().performClick()
        ui.onNodeWithText("松雪").performScrollTo().performClick()
        ui.onNodeWithText("口袋滑落  ·  31 cm  ·  松雪").assertIsDisplayed()
        ui.waitUntil(5000) { ui.onAllNodesWithText("开始录制").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("开始录制").performClick()
        ui.onNodeWithText("准备期间不采样").assertIsDisplayed()
        ui.onNodeWithText("取消准备").performClick()
        ui.onNodeWithText("本次未保存").assertExists()
        ui.onNodeWithText("  记录 · 0").performClick()
        ui.onNodeWithText("暂无测试记录").assertExists()
    }

    @Test fun testAndTextEntryWindowsAllowSystemScreenshots() {
        enterLab()
        ui.onNodeWithText("保存配置").performClick()
        ui.onNode(hasSetTextAction()).assertIsDisplayed()
        ui.runOnIdle {
            val secure = WindowManager.LayoutParams.FLAG_SECURE
            assertEquals(0, ui.activity.window.attributes.flags and secure)
            val dialog = requireNotNull(ShadowDialog.getLatestDialog().window)
            assertEquals(0, dialog.attributes.flags and secure)
        }
    }

    @Test fun swingReviewExplainsRejectionAndDistinguishesCaptureFromReplay() {
        val store = RecordStore(File(ui.activity.noBackupFilesDir, "trials"))
        val frames = buildList {
            repeat(31) { i ->
                val g = when (i) {
                    in 0..8 -> .10
                    in 9..20 -> .40
                    else -> 1.0
                }
                add(MotionSample(false, i * 10_000_000L, 0f, 0f, (g * GRAVITY).toFloat()))
                if (i == 3) add(MotionSample(true, 35_000_000L, 3f, 0f, 0f))
            }
        }
        val id = store.save(frames, TrialTags(TrialPlan("上下挥舞", "无落地", -1, false), Outcome.NO_DROP,
            recordedVersion = AppVersion("0.3.2-test", 4)))
        enterLab()
        ui.onNodeWithText("  记录 · 1").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithContentDescription("打开记录 $id").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("v0.3.2-test").assertExists()
        ui.onNodeWithContentDescription("打开记录 $id").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("查看判定依据").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("录制 v0.3.2-test (4)  ·  回放 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            .assertIsDisplayed()
        ui.onAllNodesWithText("疑似挥舞已过滤").assertCountEquals(2)
        ui.onNodeWithText("误报").assertExists()
        preview("swing-review")
        ui.onNodeWithText("查看判定依据").performScrollTo().performClick()
        ui.onNodeWithText("挥舞过滤与触发依据").assertIsDisplayed()
        ui.onAllNodesWithText("转动达到 2.5 rad/s，连续近失重占比低于 50%。").assertCountEquals(2)
        ui.onAllNodesWithText("占 40.0%", substring = true).assertCountEquals(3)
    }

    @Test fun replayConfirmCompareAndDelete() {
        val dir = File(ui.activity.noBackupFilesDir, "trials")
        val store = RecordStore(dir)
        val frames = buildList {
            repeat(300) { i ->
                val g = when (i) {
                    in 130..148 -> .06
                    in 149..151 -> 2.3
                    else -> 1.0
                }
                add(MotionSample(false, i * 10_000_000L, 0f, 0f, (g * GRAVITY).toFloat()))
                add(MotionSample(true, i * 10_000_000L, if (i in 134..153) 3f else 0f, 0f, 0f))
            }
        }
        val id = store.save(frames)
        enterLab()
        ui.onNodeWithText("  记录 · 1").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithContentDescription("打开记录 $id").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("打开记录 $id").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("确实掉落").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("未分类", substring = true).assertExists()
        ui.onNodeWithText("录制 版本未知", substring = true).assertExists()
        ui.onNodeWithText("编辑标签").performClick()
        ui.onNodeWithText("口袋滑落").performClick()
        ui.onNodeWithText("松雪").performScrollTo().performClick()
        ui.onNodeWithText("30").performScrollTo().performClick()
        ui.onNodeWithText("保存标签").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("口袋滑落  ·  30 cm  ·  松雪").fetchSemanticsNodes().isNotEmpty() }
        org.junit.Assert.assertEquals(TrialPlan("口袋滑落", "松雪"), store.tags(id).plan)
        org.junit.Assert.assertEquals(frames.size, store.read(id).size)
        ui.onNodeWithText("检出").assertDoesNotExist()
        ui.onNodeWithText("确实掉落").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("检出").fetchSemanticsNodes().size == 3 }
        ui.onAllNodesWithText("检出").assertCountEquals(3)
        preview("replay")
        ui.onNodeWithText("查看触发依据").performScrollTo().performClick()
        ui.onNodeWithText("首次触发依据").assertIsDisplayed()
        ui.onNodeWithText("知道了").performClick()
        ui.onNodeWithText("局部 · 2 秒").performScrollTo().performClick()
        ui.onNodeWithText("已应用区间").performScrollTo()
        preview("analysis")
        ui.onNodeWithText("没有掉落").performScrollTo().performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("误报").fetchSemanticsNodes().size == 3 }
        ui.onAllNodesWithText("误报").assertCountEquals(3)
        ui.onNodeWithText("删除").performClick()
        ui.onNodeWithText("确认删除").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("暂无测试记录").fetchSemanticsNodes().isNotEmpty() }
        org.junit.Assert.assertTrue(store.list().isEmpty())
    }

    @Test fun reboundExplanationShowsElapsedTimeFromFirstContact() {
        val store = RecordStore(File(ui.activity.noBackupFilesDir, "trials"))
        val frames = List(55) { i ->
            val g = when (i) {
                in 0..19 -> .05
                20 -> 2.5
                in 21..39 -> .35
                else -> 1.0
            }
            MotionSample(false, i * 10_000_000L, 0f, 0f, (g * GRAVITY).toFloat())
        }
        val id = store.save(frames, TrialTags(TrialPlan(surface = "床铺"), Outcome.DROP))
        enterLab()
        ui.onNodeWithText("  记录 · 1").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithContentDescription("打开记录 $id").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("打开记录 $id").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("查看触发依据").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("查看触发依据").performScrollTo().performClick()
        ui.onAllNodesWithText("回弹后确认 · 首次承托后 250.0 ms 触发").assertCountEquals(3)
    }

    @Test fun outdoorModeNeedsExplicitConfirmation() {
        val options = (ui.activity.application as DropApp).options
        ui.onNodeWithText("设置").performClick()
        ui.onNodeWithText("普通模式").assertIsSelected()
        ui.onNodeWithText("户外模式").performClick()
        ui.onNodeWithText("户外模式使用系统闹钟音量").assertIsDisplayed()
        ui.onNodeWithText("将播放「山谷回声」", substring = true).assertIsDisplayed()
        org.junit.Assert.assertFalse(options.outdoor)
        ui.onNodeWithText("取消").performClick()
        ui.onNodeWithText("普通模式").assertIsSelected()
        ui.onNodeWithText("户外模式").performClick()
        ui.onNodeWithText("确认音量并启用").performClick()
        ui.onNodeWithText("户外模式").assertIsSelected()
        ui.onNodeWithText("系统闹钟音量").assertIsDisplayed()
        ui.onNodeWithText("3 秒").performClick()
        preview("outdoor")
        org.junit.Assert.assertTrue(Options(ui.activity).outdoor)
        org.junit.Assert.assertEquals(3, Options(ui.activity).sound.rampSeconds)
        ui.onNodeWithText("普通模式").performClick()
        org.junit.Assert.assertFalse(Options(ui.activity).outdoor)
    }

    @Test fun singleExperimentWithNamedConfiguration() {
        val lab = (ui.activity.application as DropApp).lab
        fun setLabel(value: String, confirm: String = "保存") {
            ui.onNode(hasSetTextAction()).assertIsDisplayed()
            ui.onNode(hasSetTextAction()).performTextReplacement(value)
            ui.onNode(hasSetTextAction()).assertTextContains(value)
            ui.onNodeWithText(confirm).assertIsEnabled().performClick()
            ui.onNode(hasSetTextAction()).assertDoesNotExist()
        }
        enterLab()
        ui.onNodeWithText("添加动作").performClick()
        setLabel("动作1", "添加并选中")
        ui.onNodeWithText("更多环境").performScrollTo().performClick()
        ui.onNodeWithText("自定义环境").performClick()
        setLabel("积雪土路")
        ui.onNodeWithText("5 秒").performScrollTo().performClick()
        ui.onNodeWithText("保存配置").performScrollTo().performClick()
        setLabel("实验1")
        ui.waitUntil(5000) { ui.onAllNodesWithText("配置已保存在本机").fetchSemanticsNodes().isNotEmpty() }
        org.junit.Assert.assertEquals(lab.plan, lab.plans["实验1"])
        ui.onNodeWithText("  实验1").performClick()
        ui.onNodeWithText("新建实验").performClick()
        ui.onNodeWithText("直接掉落").assertIsSelected()
        ui.onNodeWithText("  实验配置").performClick()
        ui.onNodeWithText("使用并调整").performClick()
        ui.onNodeWithText("动作1  ·  30 cm  ·  积雪土路").assertExists()
        org.junit.Assert.assertEquals(5, lab.plan.seconds)
        ui.onNodeWithText("  实验1").performClick()
        ui.onNodeWithContentDescription("删除配置 实验1").performClick()
        ui.onNodeWithText("删除配置").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("已删除配置，历史记录已保留").fetchSemanticsNodes().isNotEmpty() }
        org.junit.Assert.assertTrue(lab.plans.isEmpty())
    }

    @Test fun quickSaveAndReusePreset() {
        enterLab()
        ui.onNodeWithText("保存配置").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("软垫实验")
        ui.onNode(hasSetTextAction()).assertTextContains("软垫实验")
        ui.onNodeWithText("保存").assertIsEnabled().performClick()
        ui.onNode(hasSetTextAction()).assertDoesNotExist()
        ui.waitUntil(5000) { ui.onAllNodesWithText("配置已保存在本机").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("  软垫实验").performClick()
        ui.onNodeWithText("使用并调整").performClick()
        ui.onNodeWithText("直接掉落").assertIsSelected()
    }

    @Test fun clearingDamagedPlansRequiresConfirmationAndKeepsTaggedRecordings() {
        val dir = File(ui.activity.noBackupFilesDir, "trials")
        val store = RecordStore(dir)
        val tags = TrialTags(TrialPlan("口袋滑落", "松雪"), Outcome.DROP)
        val id = store.save(listOf(MotionSample(false, 100000L, 0f, 0f, 1f)), tags)
        val old = dir.resolve(id.toString()).readBytes()
        val damaged = dir.resolve("plans")
        damaged.writeBytes(byteArrayOf(0x50, 0x44))
        enterLab()
        ui.onNodeWithText("保存的配置无法读取", substring = true).assertExists()
        ui.onNodeWithText("保存配置").assertIsNotEnabled()
        ui.onNodeWithText("  实验配置").performClick()
        ui.onNodeWithText("清除无法读取的配置").performClick()
        ui.onNodeWithText("取消").performClick()
        org.junit.Assert.assertTrue(damaged.exists())
        ui.onNodeWithText("清除无法读取的配置").performClick()
        ui.onNodeWithText("确认清除").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("已清除实验配置", substring = true).fetchSemanticsNodes().isNotEmpty() }
        org.junit.Assert.assertFalse(damaged.exists())
        org.junit.Assert.assertArrayEquals(old, dir.resolve(id.toString()).readBytes())
        org.junit.Assert.assertEquals(tags, store.tags(id))
        ui.onNodeWithText("新建实验").performClick()
        ui.onNodeWithText("保存配置").assertIsEnabled()
        store.putPlan("新方案", TrialPlan())
        org.junit.Assert.assertEquals(TrialPlan(), store.plans()["新方案"])
    }

    @Test fun libraryFiltersThenDeletesOnlySelectedRecords() {
        val store = RecordStore(File(ui.activity.noBackupFilesDir, "trials"))
        val still = List(40) { MotionSample(false, it * 10_000_000L, 0f, 0f, GRAVITY.toFloat()) }
        val drop = still.mapIndexed { i, sample ->
            if (i in 3..21) MotionSample(false, sample.ns, 0f, 0f, .2f) else sample
        }
        val other = store.save(still, TrialTags(TrialPlan("主动轻放", "软垫", -1, false), Outcome.NO_DROP))
        val missed = store.save(still, TrialTags(TrialPlan("口袋滑落", "松雪", 25), Outcome.DROP))
        val falseAlarm = store.save(drop, TrialTags(TrialPlan("跑步", "无落地", -1, false), Outcome.NO_DROP))
        enterLab()
        ui.onNodeWithText("  记录 · 3").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("仅误报").fetchSemanticsNodes().isNotEmpty() }
        preview("records")
        ui.onNodeWithText("仅误报").performClick()
        ui.onNodeWithContentDescription("打开记录 $falseAlarm").assertExists()
        ui.onNodeWithContentDescription("打开记录 $missed").assertDoesNotExist()
        ui.onNodeWithText("仅漏报").performClick()
        ui.onNodeWithContentDescription("打开记录 $falseAlarm").assertDoesNotExist()
        ui.onNodeWithContentDescription("打开记录 $missed").assertExists()
        ui.onNodeWithText("重置筛选").performClick()
        ui.onNodeWithText("环境").performClick()
        ui.onNode(hasText("松雪") and hasAnyAncestor(isDialog())).performClick()
        ui.onNodeWithText("筛出 1 / 3 条").assertIsDisplayed()
        ui.onNodeWithText("导出").performClick()
        ui.onNodeWithText("另存 1 条").assertIsDisplayed()
        ui.onNodeWithText("取消").performClick()
        ui.onNodeWithText("全部删除").assertDoesNotExist()
        ui.onNodeWithText("重置筛选").performClick()
        ui.onNodeWithText("多选").performClick()
        ui.onNodeWithText("导出").assertIsNotEnabled()
        ui.onNodeWithContentDescription("选择记录 $missed").performClick()
        ui.onNodeWithContentDescription("选择记录 $falseAlarm").performClick()
        ui.onNodeWithText("导出").performClick()
        ui.onNodeWithText("另存 2 条").assertIsDisplayed()
        ui.onNode(hasText("取消") and hasAnyAncestor(isDialog())).performClick()
        ui.onNodeWithText("删除选中").performClick()
        ui.onNodeWithText("确认删除").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("共 1 条").fetchSemanticsNodes().isNotEmpty() }
        org.junit.Assert.assertEquals(listOf(other), store.list())
    }

    @Test fun optInOnlyThenLabelAnAlarmAndReuseItsCustomAction() {
        val lab = (ui.activity.application as DropApp).lab
        val store = RecordStore(File(ui.activity.noBackupFilesDir, "trials"))
        ui.onNodeWithContentDescription("记录报警").assertIsOff().performClick()
        ui.onNodeWithText("取消").performClick()
        ui.onNodeWithContentDescription("记录报警").assertIsOff().performClick()
        ui.onNodeWithText("本次开启").performClick()
        ui.onNodeWithContentDescription("记录报警").assertIsOn()
        val samples = List(50) { index ->
            MotionSample(false, index * 10_000_000L, 0f, 0f, if (index in 10..25) .05f else 9.8f)
        }
        fun waitFor(text: String) = ui.waitUntil(6000) {
            ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        fun newAlarm(id: Int) {
            ui.runOnIdle { lab.saveAlarm(samples, 310_000_000L, Sensitivity.BALANCED) }
            waitFor("标注报警 #$id")
            ui.onNodeWithText("标注报警 #$id", substring = true).performScrollTo().performClick()
            waitFor("报警时的动作")
            ui.onNodeWithText("没有掉落").performClick()
        }
        newAlarm(1)
        ui.onNodeWithText("添加动作").performScrollTo().performClick()
        ui.onNode(hasSetTextAction()).performTextInput("拉上拉链")
        ui.onNodeWithText("添加并选中").performClick()
        ui.onNodeWithText("拉上拉链").assertIsSelected()
        ui.onNodeWithText("保存标签").performClick()
        waitFor("原触发点")
        org.junit.Assert.assertEquals("拉上拉链", store.tags(1).plan!!.action)
        org.junit.Assert.assertEquals(Outcome.NO_DROP, store.tags(1).outcome)
        org.junit.Assert.assertEquals(AlarmInfo(310_000_000L, Sensitivity.BALANCED), store.tags(1).alarm)
        ui.onNodeWithText("监测").performClick()
        newAlarm(2)
        waitFor("拉上拉链")
        preview("tag-alarm")
        ui.onNodeWithText("拉上拉链").performScrollTo().performClick()
        ui.onNodeWithText("保存标签").performClick()
        waitFor("原触发点")
        org.junit.Assert.assertEquals(store.tags(1), store.tags(2))
        org.junit.Assert.assertEquals(samples.size, store.read(2).size)
        org.junit.Assert.assertTrue(lab.unlabelled.isEmpty())
        preview("alarm-review")
        ui.onNodeWithContentDescription("返回").performClick()
        waitFor("仅误报")
        ui.onNodeWithText("仅误报").performClick()
        ui.onAllNodesWithText("实测误报 · 回放 3 档触发").assertCountEquals(2)
        for (id in listOf(1, 2)) ui.onNodeWithContentDescription("打开记录 $id").assertExists()
        ui.onNodeWithText("重置筛选").performClick()
        ui.onNodeWithText("全部删除").performClick()
        ui.onNodeWithText("确认删除").performClick()
        waitFor("暂无测试记录")
        ui.onNodeWithText("准备一次测试").performClick()
        ui.onNodeWithText("拉上拉链").assertExists()
    }

    @Test fun actionsCanBeAddedDirectlyAndRemovedWithoutChangingOldTrialsOrPlans() {
        val lab = (ui.activity.application as DropApp).lab
        val store = RecordStore(File(ui.activity.noBackupFilesDir, "trials"))
        val plan = TrialPlan(action = "戴上手套")
        val id = store.save(listOf(MotionSample(false, 0L, 0f, 0f, 9.8f)), TrialTags(plan))
        store.putPlan("实验甲", plan)
        enterLab()
        ui.onNodeWithText(plan.action).assertExists()
        ui.onNodeWithText("添加动作").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("未分类")
        ui.onNodeWithText("添加并选中").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextReplacement("抬手")
        ui.onNodeWithText("添加并选中").performClick()
        waitEnabled("管理")
        ui.onNodeWithText("抬手").assertIsSelected()
        ui.onNodeWithText("管理").performClick()
        ui.onNodeWithContentDescription("删除动作 直接掉落").assertDoesNotExist()
        ui.onNodeWithContentDescription("删除动作 自由挥舞").assertDoesNotExist()
        ui.onNodeWithContentDescription("删除动作 戴上手套").performClick()
        waitEnabled("完成")
        ui.onNodeWithText("完成").performClick()
        ui.onNodeWithText("监测").performClick()
        enterLab()
        ui.onNodeWithText("戴上手套").assertDoesNotExist()
        ui.onNodeWithText("抬手").assertExists()
        org.junit.Assert.assertFalse(lab.actions.names.contains(plan.action))
        assertEquals(plan, store.tags(id).plan)
        assertEquals(plan, store.plans()["实验甲"])
    }

    private fun waitEnabled(text: String) = ui.waitUntil(5000) {
        ui.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun onlyTwoActionsAreFixedAndUndoRestoresTheChoiceAndItsSettings() {
        val lab = (ui.activity.application as DropApp).lab
        enterLab()
        val original = lab.actions.names
        ui.onNodeWithText("放入口袋").performClick()
        ui.onNodeWithText("不适用").assertIsSelected()
        ui.onNodeWithText("不报警").assertIsSelected()
        ui.onNodeWithText("管理").performClick()
        ui.onNodeWithText("开始录制").assertIsNotEnabled()
        ui.onNodeWithText("直接掉落").assertIsNotEnabled()
        ui.onNodeWithText("自由挥舞").assertIsNotEnabled()
        ui.onNodeWithText("添加动作").assertDoesNotExist()
        preview("manage-actions")
        ui.onNodeWithContentDescription("删除动作 放入口袋").performClick()
        waitEnabled("撤销")
        assertEquals("直接掉落", lab.plan.action)
        ui.onNodeWithText("撤销").performClick()
        waitEnabled("完成")
        assertEquals(original, lab.actions.names)
        ui.onNodeWithText("完成").performClick()
        ui.onNodeWithText("开始录制").assertIsEnabled()
        ui.onNodeWithText("放入口袋").assertIsSelected()
        ui.onNodeWithText("不适用").assertIsSelected()
        ui.onNodeWithText("不报警").assertIsSelected()
        ui.onNodeWithText("管理").performClick()
        for (name in original) {
            ui.onNodeWithContentDescription("删除动作 $name").performClick()
            waitEnabled("完成")
        }
        ui.onNodeWithText("完成").performClick()
        ui.onNodeWithText("监测").performClick()
        enterLab()
        assertEquals(emptyList<String>(), lab.actions.names)
        ui.onNodeWithText("管理").assertDoesNotExist()
        ui.onNodeWithText("直接掉落").assertIsSelected()
        ui.onNodeWithText("自由挥舞").assertExists()
        ui.onNodeWithText("添加动作").assertIsEnabled().performClick()
        ui.onNode(hasSetTextAction()).performTextInput("手中滑落")
        ui.onNodeWithText("添加并选中").performClick()
        waitEnabled("管理")
        ui.onNodeWithText("手中滑落").assertIsSelected()
    }

    @Test fun addingAnActionOnlyAsksForItsNameAndReusesTheSelectedTestConditions() {
        val lab = (ui.activity.application as DropApp).lab
        enterLab()
        ui.onNodeWithText("自定").performClick()
        ui.onNodeWithText("+1").performScrollTo().performClick()
        ui.onNodeWithText("松雪").performScrollTo().performClick()
        ui.onNodeWithText("不报警").performScrollTo().performClick()
        ui.onNodeWithText("5 秒").performScrollTo().performClick()
        ui.onNodeWithText("添加动作").performScrollTo().performClick()
        ui.onAllNodes(hasText("预期") and hasAnyAncestor(isDialog())).assertCountEquals(0)
        ui.onAllNodes(hasSetTextAction()).assertCountEquals(1)
        ui.onNode(hasSetTextAction()).performTextInput("换手")
        ui.onNodeWithText("添加并选中").performClick()
        waitEnabled("添加动作")
        ui.onNodeWithText("换手").assertIsSelected()
        assertEquals(TrialPlan("换手", "松雪", 31, false, 5), lab.plan)
        assertEquals("换手", lab.actions.names.last())
        ui.onNodeWithText("添加动作").performScrollTo().performClick()
        ui.onNode(hasSetTextAction()).performTextInput("  换手 ")
        ui.onNodeWithText("选中已有动作").performClick()
        assertEquals(1, lab.actions.names.count { it == "换手" })
        ui.onNodeWithText("添加动作").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("自由挥舞")
        ui.onNodeWithText("选中已有动作").performClick()
        ui.onNodeWithText("自由挥舞").assertIsSelected()
        assertEquals(TrialPlan("自由挥舞", "无落地", -1, false, 5), lab.plan)
        preview("swing-selected")
    }

    @Test
    fun damagedActionsRequireExplicitResetAndDoNotAffectTheOriginalRecording() {
        val dir = ui.activity.noBackupFilesDir
        val file = File(dir, "action-labels")
        val broken = byteArrayOf(0x50, 0x44)
        file.writeBytes(broken)
        val store = RecordStore(File(dir, "trials"))
        val old = TrialTags(TrialPlan("上下挥舞", "无落地", -1, false), recordedVersion = AppVersion("0.3.2", 5))
        val id = store.save(listOf(MotionSample(false, 0L, 0f, 0f, 9.8f)), old)
        enterLab()
        ui.onNodeWithText("添加动作").assertIsNotEnabled()
        ui.onNodeWithText("重置动作列表").performClick()
        ui.onNodeWithText("取消").performClick()
        org.junit.Assert.assertArrayEquals(broken, file.readBytes())
        ui.onNodeWithText("重置动作列表").performClick()
        ui.onNodeWithText("确认重置").performClick()
        waitEnabled("管理")
        assertEquals(old, store.tags(id))
        ui.onNodeWithText("上下挥舞").assertDoesNotExist()
        ui.onNodeWithText("重复上次").performClick()
        ui.onNodeWithText("上下挥舞").assertIsSelected()
        ui.onNodeWithText("直接掉落").performClick()
        ui.onNodeWithText("上下挥舞").assertDoesNotExist()
        assertEquals(old, store.tags(id))
    }

    @Test
    @Config(qualifiers = "zh-rCN-w320dp-h710dp-320dpi")
    fun narrowGridSupportsLongLabelsWithoutHidingTheAddButton() {
        enterLab()
        val long = "从滑雪服的内侧口袋拿出戴着手套的手机"
        ui.onNodeWithText("添加动作").performClick()
        ui.onNode(hasSetTextAction()).performTextInput(long)
        ui.onNodeWithText("添加并选中").performClick()
        waitEnabled("添加动作")
        ui.onNodeWithText(long).assertIsSelected()
        ui.onNodeWithText("添加动作").assertIsDisplayed()
        preview("long-action")
        ui.onNodeWithText("管理").performClick()
        ui.onNodeWithContentDescription("删除动作 $long").performClick()
        waitEnabled("完成")
        ui.onNodeWithText("完成").performClick()
        ui.onNodeWithText(long).assertDoesNotExist()
    }
}
