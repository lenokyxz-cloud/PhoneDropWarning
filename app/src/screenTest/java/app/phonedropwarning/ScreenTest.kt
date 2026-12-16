package app.phonedropwarning

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import android.graphics.Canvas
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "zh-rCN-w393dp-h852dp-420dpi")
class ScreenTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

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
            ui.onNodeWithText(style).performClick().assertIsSelected()
        }
        ui.onNodeWithText("监测").performClick()
        ui.onNodeWithText("提醒音效").performClick()
        ui.onNodeWithText("高山哨声").performClick()
        ui.onNodeWithText("完成").performClick()
        ui.onNodeWithText("高山哨声").assertExists()
        ui.onNodeWithText("灵敏").assertIsSelected()
    }

    @Test fun planBeforeCaptureAndCancel() {
        ui.onNodeWithText("测试校正").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("开始录制").fetchSemanticsNodes().isNotEmpty() }
        preview("test")
        ui.onNodeWithText("口袋滑落").performClick()
        ui.onNodeWithText("30").assertIsSelected()
        ui.onNodeWithText("自定").performClick()
        ui.onNodeWithText("+1").performClick()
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
        ui.onNodeWithText("测试校正").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("  记录 · 1").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("  记录 · 1").performClick()
        ui.onNodeWithText("  测试记录  #$id").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("确实掉落").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("检出").assertDoesNotExist()
        ui.onNodeWithText("确实掉落").performClick()
        ui.onAllNodesWithText("检出").assertCountEquals(3)
        preview("replay")
        ui.onNodeWithText("局部 · 2 秒").performClick()
        ui.onNodeWithText("没有掉落").performClick()
        ui.onAllNodesWithText("误报").assertCountEquals(3)
        ui.onNodeWithText("删除").performClick()
        ui.onNodeWithText("确认删除").performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("暂无测试记录").fetchSemanticsNodes().isNotEmpty() }
        org.junit.Assert.assertTrue(store.list().isEmpty())
    }
}
