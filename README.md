# LedgerExporter

一个 LSPosed 模块，用于从微信、支付宝的账单页面导出 CSV 交易记录。

## 功能

- 在微信 / 支付宝账单列表页注入「导出」入口。
- 选择起止日期后自动向下翻页抓取账单数据，默认起始日期为当前日期往前推 1 个月。
- 在宿主进程内直接解析、去重并生成 CSV，保存到 `Download/LedgerExporter/账单_平台_起_止.csv`。
- 固定导出 UTF-8 BOM 与长单号防科学计数法处理，方便 Excel 打开。
- 不联网、不收集或上传任何数据，导出文件只保存在本机。
- 无需模块 App 常驻后台运行。

## 环境要求

- Android 8.0 及以上（minSdk 26）
- 已安装并启用支持 libxposed 现代 API 101+ 的 LSPosed（如 LSPosed 2.2.0）
- 微信（`com.tencent.mm`）或支付宝（`com.eg.android.AlipayGphone`）

## 安装与使用

1. 安装模块 APK。
2. 在 LSPosed 管理器中启用 LedgerExporter，作用域勾选微信和支付宝。
3. 强行停止微信 / 支付宝后重新打开。
4. 打开微信「我 → 服务 → 钱包 → 账单」或支付宝「我的 → 账单」，点击页面上的「导出」。
5. 选择起止日期并开始导出，等待 Toast 提示导出结果与文件路径。

## 构建

需要 JDK 21 和 Android SDK Platform 37。

```powershell
# Windows
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

```bash
# Linux / macOS
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

APK 产物位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 导出格式

CSV 共 12 列：交易时间、来源平台、收支类型、金额、交易对方、商品说明、支付方式、交易状态、分类、平台单号、商户单号、备注。金额为正数，收支方向由「收支类型」列表示，记录按交易时间升序排列。

- Android 10 及以上：写入公共 Downloads 下的 `LedgerExporter/` 目录。
- Android 9 及以下：写入宿主 App 专属外部目录 `Android/data/<宿主包名>/files/Downloads/LedgerExporter/`。

## 已知限制

- 导出依赖微信 / 支付宝账单页面的结构与接口，宿主版本更新后可能需要适配。
- 账单数据仅保存在当前宿主进程内存中，宿主进程被杀或页面刷新后需重新抓取。
- 长区间导出需要页面实际加载到对应月份的账单。

## 声明

本项目仅供个人学习与账单备份使用。请遵守相关法律法规及各应用的服务条款，使用风险自负。
