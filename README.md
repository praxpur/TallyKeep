# 拾账 · TallyKeep

![拾账 TallyKeep 品牌封面](docs/images/tallykeep-cover.png)

拾账是一款本地 Android 记账应用。用它记录日常收支、管理账户和预算，或把旧账单迁入同一本账。

[数据导入与备份](docs/data-and-migration.md) · [构建与测试](#构建与测试)

## 功能

- 账单与账户。手动记录收入、支出、转账和退款，支持多账本、分类、搜索、回收站和账户余额。
- 预算与报表。查看收支趋势、分类统计和日历账单，设置预算和周期记账。
- 信用账户。管理账期、还款、信用分期、提前结清和年费提醒。
- 自动记账。按需开启通知、短信或支付页面识别，在草稿箱里核对识别结果。识别受支付页面、通知内容和系统权限影响。
- 数据迁移。支持拾账备份、小布账单 JSON、微信支付和支付宝账单 CSV。历史记忆文字和 ZIP 附件可分别导入。见 [数据导入、备份与迁移](docs/data-and-migration.md)。

## 构建与测试

有仓库访问权限后，可运行 `git clone https://github.com/praxpur/TallyKeep.git` 获取源码。

准备 JDK 17、Android SDK Platform 36 和 Build-Tools 35.0.0。在 Android Studio 中打开 `android-app/`，选择本机 SDK 路径并同步 Gradle。命令行可通过 `JAVA_HOME` 指向 JDK，通过 `ANDROID_HOME` 或 `android-app/local.properties` 中的 `sdk.dir` 指定 SDK。Gradle Wrapper 使用 8.14.3。[AGP 8.11 构建环境说明](https://developer.android.com/build/releases/agp-8-11-0-release-notes)

在 Windows PowerShell 中从仓库根目录执行：

```powershell
cd android-app
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

在 macOS 或 Linux 中执行：

```sh
cd android-app
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

Debug APK 位于 `android-app/app/build/outputs/apk/debug/app-debug.apk`。最低系统版本为 Android 8.0（API 26），应用包名为 `cn.localledger.app`。如需安装到测试设备，连接设备后可运行 `adb install -r app/build/outputs/apk/debug/app-debug.apk`。已有同包名应用时，覆盖安装要求签名一致。请先从应用导出备份再更新现用设备。

## 目录

| 路径 | 内容 |
| --- | --- |
| `android-app/app/src/main/` | Java 主程序、SQLite、界面、识别和导入逻辑 |
| `android-app/app/src/test/` | JUnit 与 Robolectric 测试 |
| `android-app/app/src/androidTest/` | 设备端检查，使用测试数据或隔离数据库 |
| `android-app/assets/` | TallyKeep 图标，可用于项目介绍 |
| `docs/` | 使用与迁移说明 |
| `准备迁移数据库.py` | 将已解析的小布账单整理为用于核对的 SQLite 中间库 |

账本和导入内容保存在设备本地。手动导出的备份 JSON 为明文。提交代码或报告问题时，请使用合成数据和脱敏截图。
