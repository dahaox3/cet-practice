# 英语研习室 Android 版

适用于 Android 8.0 及以上。安装 APK 后，从首页下载题库，或选「导入发布 ZIP 或 cet6.db」导入原项目 v1.5.0 的发布文件。ZIP 可以直接选择，无需先解压。

- **轻量题库**约 44 MiB，含四级 46 套、六级 76 套、考研英语 46 套，以及听力题目、原文和解析。
- **附听力版**约 788 MiB，额外提供离线听力音频。可以在设置里直接下载，也可以导入原发布页的 `WithAudio` ZIP。建议为导入预留约 1 GiB 的空间。
- **仅导入数据库**时，仅安装 SQLite 题库。音频和考研题图随原版 ZIP 导入。

[原项目 v1.5.0 发布页](https://github.com/o-Sakurajimamai-o/cet-practice/releases/tag/v1.5.0)

## 手机上练习

- 首页可开始最新真题、继续上次练习，或按题型练习。题库支持年份、题型和考研卷别筛选。
- 单题练习页底部可翻题、打开题卡或查看原文。长按原文后选择「标记」，可在复习页回看。保存笔记和收藏后可随时查看。
- 支持听力进度拖动、前后 10 秒、倍速，以及有篇目标记的套卷跳转。退出草稿时保存听力位置。
- 作答和当前题目自动保存。交卷后可逐题看解析并重练错题。作文和翻译可对照参考作答。
- 设置可调整字号和外观，或导出、合并 Android 练习备份。练习备份只包含当前 Android 版记录，使用本版导出的 JSON 在不同 Android 设备间迁移。

## 构建

用 Android Studio 打开 `android/`，或安装 JDK 17 及 Android SDK Platform 35 后使用终端构建。

```sh
cd android
./gradlew :app:assembleDebug :app:lintDebug
```

Windows 使用 `gradlew.bat`。安装测试包位于 `android/app/build/outputs/apk/debug/app-debug.apk`。需要自行签名的发布包可通过 `./gradlew :app:assembleRelease` 生成。

APK 含界面、离线练习逻辑和听力时间标记。题库、解析、音频与题图从原项目发布文件按需导入，沿用原项目的资料权利说明。[权利说明](../LICENSE-NOTICE.md)
