package dev.kurosu.ledgerexporter.xposed

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
import dev.kurosu.ledgerexporter.export.CsvExportOptions
import dev.kurosu.ledgerexporter.export.CsvExporter
import dev.kurosu.ledgerexporter.export.CsvFileStore
import dev.kurosu.ledgerexporter.export.ExportFilter
import dev.kurosu.ledgerexporter.model.ParsedTransaction
import dev.kurosu.ledgerexporter.model.Platform
import dev.kurosu.ledgerexporter.parser.TimeParser
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/**
 * 宿主进程内的会话协调器。
 *
 * 导出入口挂在宿主 Activity 原生标题栏右上角操作区（例如「更多」按钮旁），
 * 导出面板仍由注入到账单 H5 页面的 `window.__LedgerUi` 呈现，二者通过页面事件队列与
 * `evaluateJavascript` 协调。数据解析与落盘都在模块 App 进程完成。
 */
object HostSession {

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var activityRef: WeakReference<Activity>? = null

    @Volatile
    private var evaluateAction: ((String) -> Unit)? = null

    @Volatile
    private var scrollAction: (() -> Unit)? = null

    @Volatile
    private var platform: String = ""

    private var totalCount = 0
    private var pager: AutoPagerController? = null
    private var exportFrom = 0L
    private var exportTo = 0L
    private var exportIgnoreZeroAmount = false
    private var exportIgnoreRefunded = false
    private var exportToken = 0
    private var activityHooksInstalled = false

    private val ledgerExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ledger-host-ledger").apply { isDaemon = true }
    }

    private var billPageActive = false
    private var nativeEntry: WeakReference<View>? = null
    private var nativeEntryActivity: WeakReference<Activity>? = null
    private var shrunkTitleView: WeakReference<View>? = null
    private var shrunkTitleWidth = 0

    fun installActivityHooks() {
        if (activityHooksInstalled) return
        activityHooksInstalled = true
        HookUtils.hookMethod(
            Activity::class.java,
            "onResume",
            { thisObject, _, _ ->
                val activity = thisObject as? Activity ?: return@hookMethod
                val previous = activityRef?.get()
                if (previous != null && previous !== activity) detachNativeEntry()
                activityRef = WeakReference(activity)
                main.postDelayed({
                    if (billPageActive) ensureNativeEntry(activity)
                }, ENTRY_ATTACH_DELAY_MILLIS)
            },
        )
        HookUtils.hookMethod(
            Activity::class.java,
            "onDestroy",
            { thisObject, _, _ ->
                val activity = thisObject as? Activity ?: return@hookMethod
                if (activityRef?.get() === activity) activityRef = null
                if (nativeEntryActivity?.get() === activity) detachNativeEntry()
            },
        )
    }

    /**
     * 由平台适配器在识别到账单页或账单数据时调用。
     *
     * [evaluate] / [scroll] 为可空：RPC 命中时可能还没有拿到 WebView，只更新平台与心跳。
     */
    fun onBillPageDetected(
        platformName: String,
        evaluate: ((String) -> Unit)?,
        scroll: (() -> Unit)?,
    ) {
        if (evaluate != null) evaluateAction = evaluate
        if (scroll != null) scrollAction = scroll
        if (platformName.isNotBlank()) platform = platformName
        main.post {
            pushUiConfig()
            if (billPageActive) ensureNativeEntry(activityRef?.get())
        }
    }

    /** 页面脚本上报的当前 H5 页面信息，用于判断是否在账单列表页并控制原生入口显隐。 */
    fun onPageInfo(url: String, title: String, text: String) {
        main.post {
            val active = looksLikeBillListPage(url, text)
            if (active == billPageActive) return@post
            billPageActive = active
            if (active) {
                pushUiConfig()
                ensureNativeEntry(activityRef?.get())
            } else {
                detachNativeEntry()
            }
        }
    }

    /** 由页面队列轮询器转交的开始/停止/关闭等 UI 事件。 */
    fun onUiEvent(event: String, data: String) {
        var fromMillis = 0L
        var toMillis = 0L
        var ignoreZeroAmount = false
        var ignoreRefunded = false
        runCatching {
            val json = JSONObject(data)
            fromMillis = json.optLong("fromMillis", 0L)
            toMillis = json.optLong("toMillis", 0L)
            ignoreZeroAmount = json.optBoolean("ignoreZeroAmount", false)
            ignoreRefunded = json.optBoolean("ignoreRefunded", false)
        }
        main.post {
            when (event) {
                "start" -> if (fromMillis > 0L && toMillis > fromMillis) {
                    startExport(fromMillis, toMillis, ignoreZeroAmount, ignoreRefunded)
                }
                "stop" -> pager?.stop("已手动停止")
                "close" -> if (pager != null) pager?.stop("已手动停止")
            }
        }
    }

    /** 由 [PageQueuePoller] 在拿到页面载荷时调用，直接在宿主进程解析并合并。 */
    fun onCapturedPayload(
        platformName: String,
        source: String,
        urlOrOp: String,
        payload: String,
    ) {
        ledgerExecutor.execute {
            val summary = runCatching {
                HostLedger.ingest(platformName, source, urlOrOp, payload)
            }.getOrElse {
                HookUtils.logError("宿主进程解析载荷失败", it)
                return@execute
            }
            main.post {
                if (platform.isEmpty()) platform = platformName
                totalCount = summary.totalCount
                if (summary.parsedCount > 0) {
                    updateUiStatus("已入库 $totalCount 条 · 已翻到 ${formatDate(summary.earliestTxMillis)}")
                    pager?.onServerResponse(
                        insertedCount = summary.insertedCount,
                        earliestTxMillis = summary.earliestTxMillis,
                        hasMore = summary.hasMore,
                    )
                }
            }
        }
    }

    private fun looksLikeBillListPage(url: String, text: String): Boolean {
        val lowerUrl = url.lowercase()
        return when (platform) {
            "ALIPAY" -> lowerUrl.contains("180020010001250615") || text.contains("搜索交易记录")
            "WECHAT" -> lowerUrl.contains("wx.tenpay.com") ||
                lowerUrl.contains("userroll") ||
                lowerUrl.contains("bill_list")
            else -> false
        }
    }

    private fun ensureNativeEntry(activity: Activity?) {
        if (platform != "ALIPAY") return
        if (activity == null || activity.isFinishing) return
        val existing = nativeEntry?.get()
        if (existing != null && existing.parent != null && nativeEntryActivity?.get() === activity) return
        if (activityRef?.get() !== activity) return
        val decor = activity.window?.decorView ?: return
        val moreButton = findMoreButton(decor) ?: return
        val anchor = findTitleActionAnchor(moreButton, decor.width.takeIf { it > 0 } ?: 1080) ?: return
        val bar = anchor.parent as? ViewGroup ?: return
        val button = createNativeEntryButton(activity)
        val placed = addEntryToBar(activity, bar, anchor, button)
        if (!placed) return
        nativeEntry = WeakReference(button)
        nativeEntryActivity = WeakReference(activity)
        shrinkTitleSibling(activity, bar, anchor, buttonWidthPx(activity))
    }

    private fun createNativeEntryButton(activity: Activity): TextView {
        val accent = if (platform == "WECHAT") 0xFF07C160.toInt() else 0xFF1677FF.toInt()
        return TextView(activity).apply {
            text = "导出"
            contentDescription = "导出账单"
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
            isFocusable = true
            setOnClickListener { openExportPanel() }
        }
    }

    private fun addEntryToBar(activity: Activity, bar: ViewGroup, anchor: View, button: TextView): Boolean {
        val width = buttonWidthPx(activity)
        return when (bar) {
            is RelativeLayout -> {
                if (anchor.id == View.NO_ID) return false
                val params = RelativeLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                    addRule(RelativeLayout.LEFT_OF, anchor.id)
                    addRule(RelativeLayout.CENTER_VERTICAL)
                    rightMargin = dp(activity, 2)
                }
                bar.addView(button, params)
                true
            }
            is LinearLayout -> {
                val index = bar.indexOfChild(anchor).coerceAtLeast(0)
                val params = LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                    gravity = Gravity.CENTER_VERTICAL
                }
                bar.addView(button, index, params)
                true
            }
            else -> false
        }
    }

    private fun shrinkTitleSibling(activity: Activity, bar: ViewGroup, anchor: View, reservedPx: Int) {
        var widest: View? = null
        var widestWidth = 0
        for (i in 0 until bar.childCount) {
            val child = bar.getChildAt(i)
            if (child === anchor || child is TextView && child.contentDescription == "导出账单") continue
            if (child.visibility != View.VISIBLE || child.width <= widestWidth) continue
            widest = child
            widestWidth = child.width
        }
        val title = widest ?: return
        if (title.width <= reservedPx * 2) return
        val params = title.layoutParams ?: return
        shrunkTitleView = WeakReference(title)
        shrunkTitleWidth = params.width
        params.width = (title.width - reservedPx).coerceAtLeast(dp(activity, 80))
        title.layoutParams = params
    }

    private fun detachNativeEntry() {
        val button = nativeEntry?.get()
        if (button != null) {
            runCatching { (button.parent as? ViewGroup)?.removeView(button) }
        }
        nativeEntry = null
        nativeEntryActivity = null
        val title = shrunkTitleView?.get()
        if (title != null) {
            runCatching {
                val params = title.layoutParams
                if (params != null && shrunkTitleWidth != 0) {
                    params.width = shrunkTitleWidth
                    title.layoutParams = params
                }
            }
        }
        shrunkTitleView = null
        shrunkTitleWidth = 0
    }

    private fun findTitleActionAnchor(moreButton: View, rootWidth: Int): View? {
        var child: View = moreButton
        var parent = moreButton.parent as? ViewGroup
        var depth = 0
        while (parent != null && depth < 4) {
            if (parent.width > rootWidth * 0.5 && parent.height in 60..360) {
                return child
            }
            child = parent
            parent = parent.parent as? ViewGroup
            depth++
        }
        return null
    }

    private fun findMoreButton(root: View): View? {
        val rootWidth = root.width.takeIf { it > 0 } ?: 1080
        var best: View? = null
        var bestScore = 0
        var visited = 0
        fun walk(view: View) {
            if (visited >= 1200) return
            visited++
            if (view.visibility != View.VISIBLE) return
            val idName = runCatching { view.resources.getResourceEntryName(view.id) }.getOrNull() ?: ""
            val desc = view.contentDescription?.toString().orEmpty()
            val descriptor = "$desc $idName".lowercase()
            val rect = Rect()
            view.getGlobalVisibleRect(rect)
            val inTopRight = rect.top < 420 && rect.right > rootWidth * 0.65 && rect.width() in 10..320 && rect.height() in 10..260
            if (inTopRight) {
                var score = 0
                if (descriptor.contains("更多") || descriptor.contains("more")) score += 4
                if (idName.contains("rightbutton1") || idName.contains("right_button") || descriptor.contains("menu") || descriptor.contains("菜单")) score += 3
                if (view.isClickable) score += 1
                if (score > bestScore) {
                    bestScore = score
                    best = view
                }
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
        }
        walk(root)
        return best
    }

    private fun openExportPanel() {
        main.post {
            pushUiConfig()
            evaluate("window.__LedgerUi && window.__LedgerUi.open();")
        }
    }

    private fun pushUiConfig() {
        val options = CsvExportOptions()
        val config = JSONObject().apply {
            put("defaultMonths", 1)
            put("includeBom", options.includeBom)
            put("guardLongNumbers", options.guardLongNumbers)
            put("platform", platform)
            put("title", "导出${platformLabel()}账单")
        }
        evaluate("window.__LedgerUi && window.__LedgerUi.configure($config);")
    }

    private fun startExport(
        fromMillis: Long,
        toMillis: Long,
        ignoreZeroAmount: Boolean,
        ignoreRefunded: Boolean,
    ) {
        exportToken++
        val token = exportToken
        exportFrom = fromMillis
        exportTo = toMillis
        exportIgnoreZeroAmount = ignoreZeroAmount
        exportIgnoreRefunded = ignoreRefunded
        pager?.stop("重新开始")
        evaluate("window.__LedgerUi && window.__LedgerUi.setRunning(true);")
        pager = AutoPagerController(
            scrollPage = { scrollAction?.invoke() },
            onStatus = { text -> main.post { updateUiStatus(text) } },
            onFinished = { reason -> main.post { onPagerFinished(token, reason) } },
        ).apply {
            setCutoff(fromMillis)
            start()
        }
    }

    private fun onPagerFinished(token: Int, reason: String) {
        if (token != exportToken) return
        val from = exportFrom
        val to = exportTo
        if (from <= 0L || to <= from) {
            setRunningUi(false)
            return
        }
        val rows = ExportFilter.apply(
            HostLedger.exportRows(platform, from, to),
            ignoreZeroAmount = exportIgnoreZeroAmount,
            ignoreRefunded = exportIgnoreRefunded,
        )
        if (rows.isEmpty()) {
            setRunningUi(false)
            updateUiStatus("所选时间范围内没有记录")
            return
        }
        val context = activityRef?.get()?.applicationContext ?: run {
            setRunningUi(false)
            updateUiStatus("导出失败：当前页面不可用")
            return
        }
        updateUiStatus("$reason，正在生成 CSV…")
        ledgerExecutor.execute {
            val result = runCatching { writeCsv(context, rows, from, to) }
            main.post { onExportFinished(token, rows.size, result) }
        }
    }

    private fun writeCsv(
        context: Context,
        rows: List<ParsedTransaction>,
        fromMillis: Long,
        toMillis: Long,
    ): CsvFileStore.SavedFile {
        val options = CsvExportOptions()
        val fileName = "账单_${Platform.fromName(platform).displayName}_${TimeParser.formatDate(fromMillis)}_${TimeParser.formatDate(toMillis - 1)}.csv"
        return CsvFileStore.save(context, fileName) { output ->
            CsvExporter.write(output, rows, options)
        }
    }

    private fun onExportFinished(
        token: Int,
        rowCount: Int,
        result: Result<CsvFileStore.SavedFile>,
    ) {
        if (token != exportToken) return
        pager = null
        result.onSuccess { saved ->
            closeUi()
            toast("已导出 $rowCount 条\n${saved.displayPath}")
        }.onFailure { error ->
            setRunningUi(false)
            updateUiStatus("导出失败：${error.message ?: error.javaClass.simpleName}")
        }
    }

    private fun updateUiStatus(text: String) {
        evaluate("window.__LedgerUi && window.__LedgerUi.setStatus(${JSONObject.quote(text)});")
    }

    private fun setRunningUi(running: Boolean) {
        evaluate("window.__LedgerUi && window.__LedgerUi.setRunning($running);")
    }

    private fun closeUi() {
        evaluate("window.__LedgerUi && window.__LedgerUi.close();")
    }

    private fun evaluate(script: String) {
        evaluateAction?.invoke(script)
    }

    private fun platformLabel(): String = when (platform) {
        "WECHAT" -> "微信"
        "ALIPAY" -> "支付宝"
        else -> ""
    }

    private fun formatDate(millis: Long): String =
        if (millis > 0L) TimeParser.formatDate(millis) else "…"

    private fun toast(text: String) {
        val activity = activityRef?.get() ?: return
        runCatching { Toast.makeText(activity, text, Toast.LENGTH_LONG).show() }
    }

    private fun buttonWidthPx(activity: Activity): Int = dp(activity, 50)

    private fun dp(activity: Activity, value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        activity.resources.displayMetrics,
    ).toInt()

    private const val ENTRY_ATTACH_DELAY_MILLIS = 500L
}
