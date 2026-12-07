# 六级听记

安卓手机离线英汉词典和单词播放器。查到的词自动保存，可按分组和熟悉度复习，后台循环朗读英文、逐个字母和主要中文释义。支持 Android 8.0 及以上。查词和单词本可直接离线使用。播放前需要系统具备离线英语和普通话语音。

## 从手机开始

将签名 APK 下载到手机并点击安装。手机如询问是否允许所用文件管理器安装应用，按系统提示开启后返回安装。第一次打开先查 adapt，再到「单词本」确认它已保存。到「设置」检测英语和普通话，安装缺少的语音后可用「试听」检查。试听依次读 example、E–X–A–M–P–L–E 和「例子」。来电暂停可在「设置」开启。[下载六级听记 1.0.3 签名 APK](https://github.com/Kyrie-Wang-demo/Cet6Listen/releases/download/v1.0.3/Cet6Listen-1.0.3.apk)

### 配置离线语音

先在六级听记的「设置」查看英语和普通话状态。点「安装语音包」打开安卓的文字转语音设置，选择已安装这两种离线声音的引擎。设置完成后回到六级听记，点「重新检测」和「试听」。

如果系统引擎缺少语音，Android 10 及以上可以安装 SherpaTTS。在 Manage Languages 中添加 `en_US-lessac-medium` 和 `zh_CN-huayan-medium`，然后在 SherpaTTS 主页勾选「Apply system settings (speed / pitch) for use as system-wide TTS engine」，让六级听记的语速设置生效。在安卓的文字转语音设置中把 SherpaTTS 选为首选引擎。语音模型下载完成后就可以断网使用。[SherpaTTS 下载](https://f-droid.org/en/packages/org.woheller69.ttsengine/)

## 从源码开始

1. 安装并打开 Android Studio。首次启动时选择 Standard，并按向导安装 SDK。
2. 在欢迎页点 **Open**，选择源码中包含 `settings.gradle.kts` 的目录。如果 Android Studio 已打开其他项目，从 **File → Open** 打开。
3. 通过 **Tools → SDK Manager** 安装 **Android SDK Platform 36** 和 **Android SDK Platform-Tools**。如 IDE 提示配置 Android SDK，选择 SDK Manager 显示的 SDK 路径。打开 **Settings → Build, Execution, Deployment → Build Tools → Gradle**，Gradle JDK 选择 Android Studio 自带的 JDK 或 JDK 17 以上。
4. 将词库 ZIP 解压到 `app/src/main/assets/dictionary`，确认该目录下直接包含 `ecdict.db`。也可以用 Python 3.10 以上按下文重建。随后点 **File → Sync Project with Gradle Files**。[下载预生成词库](https://github.com/Kyrie-Wang-demo/Cet6Listen/releases/download/v1.0.3/ecdict-db.zip)
5. 手机上打开开发者选项和 USB 调试，用数据线连接电脑。屏幕弹出「允许 USB 调试」时确认。也可在 **Tools → Device Manager** 创建一台 Android 虚拟手机。
6. 在 Studio 顶部选择 app 和目标手机，点绿色运行按钮。等待首次构建与安装，手机会打开「六级听记」。Gradle 第一次构建需要联网下载依赖。
7. 用 [分阶段验收清单](docs/阶段验收.md) 检查各项功能。已在模拟器通过的项目见 [实测记录](docs/实测记录.md)。蓝牙、耳机按键、真实来电和语音音色使用你的手机实测。

[Android Studio 安装](https://developer.android.com/studio/install) · [连接真机](https://developer.android.com/studio/run/device)

### 重建内置词库

在 Android Studio 底部 **Terminal** 确认路径位于项目根目录。

```powershell
python --version
python tools/build_dictionary.py
```

脚本下载固定提交的 ECDICT，逐文件校验 SHA-256，生成 app/src/main/assets/dictionary/ecdict.db 和许可文件。如果电脑上已有同一版本的三个原始文件，把 ecdict.csv、lemma.en.txt 和 LICENSE 放在同一目录后执行以下命令。

```powershell
python tools/build_dictionary.py --source-dir path/to/ECDICT
```

成功后会显示 770,611 个词条、5,407 个六级标记词和 95,134 条词形关系。下载和转换发生在构建电脑上，手机查词时直接使用内置数据库。 [ECDICT 项目](https://github.com/skywind3000/ECDICT/tree/39cfb9672c0906b63569e0453c2e6abfb9ab182a)

### 在 PowerShell 测试和打包

如果 PowerShell 默认 Java 不是 Android Studio 使用的 JDK，可以把下面的示例路径替换为你的 JDK 安装目录。

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk'
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
.\gradlew.bat :app:connectedDebugAndroidTest
```

- 单元测试报告在 app/build/reports/tests/testDebugUnitTest/index.html。
- 设备测试报告在 app/build/reports/androidTests/connected/debug/index.html。执行设备测试前先连接一个模拟器或测试手机。
- 测试 APK 在 app/build/outputs/apk/debug/app-debug.apk。
- 如果设备测试执行器还在下载 Gradle 组件，可先生成测试 APK，再用 Android SDK 自带的 adb 运行。用测试设备执行以下命令。
开发安装用的 APK 使用调试签名。换签名会影响原安装升级。可先从调试版导出单词本，再在正式版中导入。

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
& $adb install -r .\app\build\outputs\apk\debug\app-debug.apk
& $adb install -r -t .\app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
& $adb shell am instrument -w com.cet6listen.app.test/androidx.test.runner.AndroidJUnitRunner
```

### 打包个人签名 APK

在 Android Studio 选 **Build → Generate Signed App Bundle or APK → APK**，选 app，点击 **Create new**。把密钥库保存在源码目录之外，为密钥和密钥库保存可靠的密码。选择 release，完成后在 IDE 的通知中打开生成目录。

使用命令行时，可以准备一个仅自己可读的 signing.properties 文件，填入以下四项。Windows 文件路径使用正斜杠。

```properties
storeFile=D:/YourPrivateFolder/cet6-listen.p12
storePassword=你的密钥库密码
keyAlias=你的别名
keyPassword=你的密钥密码
```

```powershell
$env:CET6_SIGNING_PROPERTIES = 'D:\YourPrivateFolder\signing.properties'
.\gradlew.bat :app:assembleRelease
```

签名 APK 位于 `app/build/outputs/apk/release/app-release.apk`。发布升级时使用原签名，并提高 `versionCode`，例如构建时加上 `-Pcet6VersionCode=6`。覆盖安装前可以从 App 导出一份备份。[Android APK 打包](https://developer.android.com/build/building-cmdline) · [Android 应用签名](https://developer.android.com/studio/publish/app-signing)

## 代码位置

| 路径 | 内容 |
|---|---|
| app/src/main/java/com/cet6listen/app/ui | Compose 页面、ViewModel 和主题 |
| app/src/main/java/com/cet6listen/app/data | Room 词典和单词本、设置和 JSON 备份 |
| app/src/main/java/com/cet6listen/app/playback | TextToSpeech、播放队列、MediaSession 和后台中断处理 |
| app/src/main/assets/dictionary | 词库放置目录、词库来源和 ECDICT 许可 |
| gradle/libs.versions.toml | Kotlin、Compose、Room、Media3 和其他依赖 |
| app/src/test 与 app/src/androidTest | 单元和 Android 设备测试 |
| tools/build_dictionary.py | 可复现的内置词库生成脚本 |
