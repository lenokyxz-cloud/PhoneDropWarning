# 本地 Android 开发

双击项目根目录的 `dev.cmd`，即可用项目自带的 Android Studio 打开工程。首次打开可能出现 IDE 初始设置向导。若提示选择 SDK，请指定项目中的 `.local\android-sdk`。Gradle 使用 JDK 21，IDE 自身使用随附的 JBR。

当前为简体中文界面的本地调试版，支持手动监测、三档灵敏度、内置音效试听与响铃、单次测试录制和本机回放。尚未完成真机验证。批量比较、自动校正与应用校正参数留待后续开发。

## 在项目目录中运行

| PowerShell 命令 | 用途 |
| --- | --- |
| `.\dev.cmd` | 打开本地 Android Studio |
| `.\dev.cmd doctor` | 检查 JDK、ADB、AAPT2、Studio 和 Gradle |
| `.\dev.cmd verify` | 离线构建 Debug APK，运行单元测试和 Android Lint，列出 APK 权限并验证签名 |
| `.\dev.cmd --offline :app:testDebugUnitTest` | 单独运行本地单元测试 |
| `.\dev.cmd --offline -PscreenTests :app:testDebugUnitTest` | 加跑模拟 Android 的界面和服务测试，不连接手机 |
| `.\dev.cmd --offline :app:assembleDebug` | 只构建 Debug APK |
| `.\dev.cmd install` | 向已连接并授权 USB 调试的 Android 测试机安装调试版 |

调试包输出到 [app-debug.apk](app/build/outputs/apk/debug/app-debug.apk)，检查结果见[单元测试报告](app/build/reports/tests/testDebugUnitTest/index.html)和 [Lint 报告](app/build/reports/lint-results-debug.html)。新增或升级依赖后，先联网运行一次 `.\dev.cmd :app:assembleDebug :app:testDebugUnitTest :app:lintDebug` 补齐缓存，再使用离线验证。命令不会提交或推送 Git 变更。

模拟 Android 测试用 Robolectric 和 Compose，测试代码及其依赖不会打入 APK。换一台电脑时，首次运行带 `-PscreenTests` 的命令需要去掉 `--offline` 下载测试依赖。可额外传入 `-PpreviewScreens`，在 `app/build/previews/` 下查看模拟界面，回放使用合成样本。模拟结果不能验证锁屏采样、外放音量和雪地识别率。

## 当前配置

- Android Studio Rabbit 3（Windows 免安装版），Temurin JDK 21，Gradle Wrapper 8.13，Android Gradle Plugin 8.13.2，Kotlin 2.2.21 和 Jetpack Compose。
- Android SDK Platform 36、Build Tools 35.0.0、Platform Tools 37.0.3。最低 Android 8.0（API 26），编译与目标 API 为 36。应用 ID 暂定为 `app.phonedropwarning`。
- `.local` 包含 IDE、SDK、JDK、Gradle 缓存和调试密钥。它和 `local.properties`、`.gradle`、构建产物均由 Git 忽略。不要把这些目录随源文件分享。此启动器用于当前电脑，单独复制源码不会带走工具链。
- `dev.cmd` 只为当前进程设置开发环境。系统的 Java 和 PATH 保持原样。若将整个目录迁移到其他位置，请同步修改 `local.properties`、`.gradle/config.properties`、`.local/studio.properties` 和 `.local/gradle-home/gradle.properties` 中的本机路径。

## 真机验证

连接手机后，在手机上确认是否允许这台电脑进行 USB 调试。执行 `.\dev.cmd install` 或在 Android Studio 中选择设备运行 `app`。完成后可关闭 USB 调试。本地签名验证和静态检查无法替代[真机测试](TESTING.md)。
