# AGENTS.md — LedgerExporter

## 项目定位

- LSPosed 模块 APK，包名 `dev.kurosu.ledgerexporter`。
- 页面载荷解析、内存去重、自动翻页和 CSV 生成都在被注入的宿主进程内完成（微信 `com.tencent.mm`、支付宝 `com.eg.android.AlipayGphone`）。
- 模块 App 只提供设置页与框架服务状态；模块 App 进程不需要常驻运行。不要新增常驻服务、回环 IPC、SQLite 缓存或前台通知。
- 导出入口按平台实现：支付宝在原生标题栏搜索框内插入原生「导出」按钮；微信在账单 H5 页面「查找交易」按钮右侧插入页面内绿色「导出」按钮。导出面板默认起始日期为当前日期往前推 1 个月，生成文件写入 `Download/LedgerExporter/账单_平台_起_止.csv`。

## 技术栈与构建

- Gradle wrapper 9.4.1，AGP 9.2.1，Kotlin 2.2.10（Compose 插件），版本目录在 `gradle/libs.versions.toml`。
- compileSdk 37 / targetSdk 36 / minSdk 26，Java 11，Compose BOM 2026.02.01 + material3。
- 使用 libxposed 现代 API 102（库版本 102.0.0）：
  - `compileOnly(libs.libxposed.api)`，严禁进入 runtime classpath 或 APK（运行时由 LSPosed 提供）；
  - 模块 App 用 `implementation(libs.libxposed.service)` 通过 `XposedServiceHelper` 判断激活状态；`XposedProvider` 由该库合并进清单。
- 单元测试使用 JUnit4；纯 JVM 下 Android 的 `org.json` 是桩，必须保留 `testImplementation(libs.org.json)`。
- 构建与测试：

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
# 产物：app\build\outputs\apk\debug\app-debug.apk
```

## 模块边界与目录约定

代码在 `app/src/main/java/dev/kurosu/ledgerexporter/`：

- `xposed/`：运行在微信/支付宝宿主进程内，只允许 Android SDK + `org.json` + libxposed API + 本仓库纯 Kotlin 类。可以引用 `parser/`、`model/`、`export/`，禁止引用 `androidx.compose.*`、`data.*`、`ui.*`、`R`。宿主侧承担解析、内存去重与 CSV 生成。
- `parser/`：纯函数解析层，按平台由 `ParserRegistry` 路由到 `WeChatBillParser` / `AlipayBillParser`；公共工具包括 `AmountParser`、`TimeParser`、`DedupKey`、`JsonBillWalker`、`JsonFields`、`DirectionResolver`、`PageFlags`。
- `model/`：`Platform`（WECHAT/ALIPAY）、`TxDirection`、`ParsedTransaction`（金额统一为非负分 `amountCents`，方向单独记录）。
- `export/`：`CsvExporter`（12 列标准 CSV、RFC 4180、CRLF、可选 UTF-8 BOM、15 位以上纯数字前置 `\t` 防科学计数法）、`CsvExportOptions`、`CsvFileStore`。
- `ui/`：Compose `SettingsScreen` 与 `theme/`；`MainActivity` 只展示激活状态，不提供导出格式或时间设置项。
- 入口：`LedgerApp`、`MainActivity`、`META-INF/xposed/{java_init.list,scope.list,module.prop}` → `xposed.HookEntry`（继承 `XposedModule`）。

## 开发约束

### LSPosed 入口与 Hook

- 模块入口必须是带公开无参构造函数的 `class HookEntry : XposedModule()`，不要改成 `object`；入口类名由 `META-INF/xposed/java_init.list` 指定。
- 模块元数据使用 `META-INF/xposed/module.prop`（minApiVersion=101、targetApiVersion=102、staticScope=true）、`scope.list`（只包含微信与支付宝，不要加入模块自身）和清单的 `android:label` / `android:description`。
- 禁止恢复 `assets/xposed_init`、`xposed*` manifest meta-data、`xposedsharedprefs`、`MODE_WORLD_READABLE`、`XSharedPreferences` 或 `ModuleStatus` 自检；激活状态只能通过 `XposedServiceHelper` 的服务绑定判断。
- 在 `onModuleLoaded` 记录进程名并 `HookUtils.attach(this)`；在 `onPackageReady` 用 `HostTargets.isTargetProcess` 过滤目标包与进程白名单，并传入宿主 ClassLoader。
- 宿主适配器安装必须通过 Hook `Instrumentation.callApplicationOnCreate` 拿 `Application.classLoader`（微信 Tinker、支付宝 Quinox），用 `AtomicBoolean` 保证每进程只装一次，并保留 5 秒延迟兜底。
- `HookUtils` 的 Hook 统一使用 `XposedInterface.hook(Executable).setExceptionMode(PROTECTIVE).intercept`，只封装 after 回调（先 `chain.proceed()` 再通知）。所有反射、Hook 与回调必须 `runCatching` 包裹，失败只写框架日志（Tag `LedgerExporter`），绝不能把异常抛给宿主导致宿主崩溃。
- 类暂时找不到时用 `hookAllMethodsWithRetry`（间隔 3s / 8s / 20s / 45s）；`hookAllMethods` 只匹配类声明的方法，不要改变这一语义。反射调用用 `HookUtils` 的安全方法，匹配方法时沿父类查找并处理基本类型装箱。

### 导出默认值

- 设置页只显示激活状态，不提供导出格式开关、默认时间跨度或其他配置项；不要在模块 App 重新添加这些选项，也不要引入跨进程设置同步。
- 导出固定使用 `CsvExportOptions()` 默认值：`includeBom = true`、`guardLongNumbers = true`；`HostSession.pushUiConfig()` 和 `writeCsv()` 都使用该默认值，`BillPageScripts` 对外暴露的同名字段保持为 true。
- 导出面板默认起始日期固定为近 1 个月（`HostSession.pushUiConfig()` 传 `defaultMonths = 1`），不提供默认跨度配置；保留 `CsvExporter` / `CsvExportOptions` 的 options 参数与单测契约。

### 宿主适配与页面通信

- 微信 `WeChatHooker`：Hook `com.tencent.xweb.WebView#evaluateJavascript`，从含 `nativeWXPayCgiTunnel` 的脚本中用括号配平提取 `WeixinJSBridge._handleMessageFromWeixin({…})` JSON，取 `__json_message.__params.respbuf` 交 `HostSession.onCapturedPayload`；`loadUrl` / `evaluateJavascript` 命中账单 URL 或脚本特征（`userroll` / `wx.tenpay` / `bill_list` 等）时注入 `BillPageScripts.wechat()`。金额口径固定：`total_fee` / `fee_amount` 按分，`fee` / `amount` 等按元，不做长度猜测。
- 支付宝 `AlipayHooker`：按候选 RPC 类列表 Hook `rpcCall`，从参数中选 `operationType`（含点号且不以 `{`/`<` 开头）并以 `bill|trade|consume|querybill` 过滤，从返回值 `getResponse()` / 响应字段 `response` 取明文 JSON 交 `HostSession.onCapturedPayload`；按候选 WebView 类（`H5WebView`、`AndroidWebView`、`NXWebView`、`UcWebView`）Hook `evaluateJavascript` / `loadUrl`，命中账单特征后注入 `BillPageScripts.alipay()`。金额按元，方向由正负号或方向字段判定。
- 不要依赖 `addJavascriptInterface` 做 JS 到 Java 的通道：支付宝 H5 容器注册接口后页面仍拿不到 bridge。页面脚本把载荷与 UI 事件写入 `window.__ledgerQueue`，由 `PageQueuePoller` 每 450ms 用带 `android.webkit.ValueCallback` 的 `evaluateJavascript` 拉取并分发。
- `BillPageScripts.alipay()` 包装 `AlipayJSBridge.call('rpc', …)`、`XMLHttpRequest` 与 `fetch`，按 `bill|trade|consume|querybill|bizInNo|consumeFee|tradeNo|billList` 过滤响应；`BillPageScripts.wechat()` 包装 `XMLHttpRequest` / `fetch`。脚本只旁路拷贝，不主动发请求，用 `window.__ledgerHooked` 防重复注入。
- 导出面板必须使用 Shadow DOM 隔离样式，提供起止日期、开始/停止、状态与关闭；`window.__LedgerUi` 暴露 `open`/`close`/`configure`/`setStatus`/`setRunning`，由 `HostSession` 通过 `evaluateJavascript` 控制。面板字体/圆角从宿主元素 `getComputedStyle` 推导，强调色固定：支付宝 `#1677FF`、微信 `#07C160`。改动页面脚本时同步检查 `BillPageScripts`、`PageQueuePoller`、`HostSession` 和两个平台适配器的调用签名，并保持 `ValueCallback` 返回字符串。
- `HostSession` 根据页面脚本上报的 URL/文本判断是否在账单列表页。支付宝在 `Activity.onResume` 后扫描视图树，在原生标题栏找右上角「更多」按钮（`contentDescription` 含「更多」且位于顶部右侧），在其标题栏容器插入原生「导出」TextView 并缩窄左侧标题避免重叠；`ensureNativeEntry` 只对 `ALIPAY` 生效。微信不插入原生标题栏按钮，由页面脚本创建 `__ledger-wechat-entry`，在文本为「查找交易」的胶囊右侧固定定位插入「导出」按钮（每 500ms 按目标 rect 更新，找不到时隐藏）。
- 支付宝账单列表页 URL 特征为 `render.alipay.com/p/yuyan/180020010001250615/...`（兼容页面文本「搜索交易记录」）；分析页为 `...180020010000004039...`，进入分析页必须移除入口。页面事件通过 `HostSession.onUiEvent` 驱动自动翻页/停止/关闭。不要尝试修改宿主「更多」菜单本身：支付宝 `setOptionMenu` 不是向已有「…」菜单追加项目，微信没有可靠通用菜单 JSAPI。
- `AutoPagerController` 只调用页面内 `window.__ledgerScrollNextPage()` 触发宿主分页，随机间隔 1.5~2.8s；熔断条件：抓到起始日期之前 / `hasMore=false` / 连续 3 页无新增 / 手动停止 / 400 页上限；计时用主线程 `Handler`。
- 捕获载荷交 `HostLedger` 在单线程 executor 中解析/去重；结束时在 executor 中调用 `CsvExporter` + `CsvFileStore` 写 CSV，成功/失败回主线程更新面板或 Toast。`HostLedger` 只用内存 `LinkedHashMap<dedupKey, ParsedTransaction>`，复用 `ParserRegistry`、`DedupKey`、`PageFlags`；同一去重键冲突时只补全空字段；导出按平台与时间区间 `>= from && < to` 筛选，不持久化。
- 页面改版导致入口不出现时，更新 `HostSession.looksLikeBillListPage` / `findMoreButton` 或 `BillPageScripts.positionWechatEntry` / `findWechatSearchButton`；字段口径变化时更新 `ParserRegistry` 与两个平台的候选字段和金额口径。改动解析器时同步补充/更新 `app/src/test/java/dev/kurosu/ledgerexporter/` 下对应 JVM 单测并运行 `:app:testDebugUnitTest`。页面刷新会清空 WebView 当前文档的 `__ledgerQueue`（最多 300 条待拉取项），宿主进程被杀后内存账本清空，这是预期行为，不要通过持久化或常驻进程规避。

### 导出与存储

- CSV 统一 12 列：交易时间、来源平台、收支类型、金额、交易对方、商品说明、支付方式、交易状态、分类、平台单号、商户单号、备注；金额为正数、方向由收支类型表达；按 `tx_time_millis ASC` 排序。
- 文件名：`账单_${平台}_${起始日期}_${结束日期}.csv`，结束日期按 `toMillis - 1` 格式化。
- `CsvFileStore`：Android 10+ 用 MediaStore 写 `Download/LedgerExporter/`（`IS_PENDING` 保护）；Android 9 及以下退化到宿主 App 专属目录 `getExternalFilesDir(DOWNLOADS)/LedgerExporter`，Toast 路径要体现实际位置。
- 区间无记录或写入失败时在面板显示错误且不关闭面板；成功后关闭面板并 Toast 显示行数与 `Download/LedgerExporter/...`。不要恢复旧版缓存条数、清空缓存、最近导出/分享等依赖旧 IPC/DB 的功能。

## 修改原则

- 最小改动，保留现有公开契约与错误语义；`xposed/` 的隔离规则是硬约束。
- 保留现有功能、配置键和错误语义；不顺手调整格式、命名、依赖、测试或 CI。
- 发现范围外问题时只在交付说明中提出建议，不直接修改。
