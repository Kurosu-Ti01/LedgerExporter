package dev.kurosu.ledgerexporter.xposed.alipay

import android.webkit.ValueCallback
import dev.kurosu.ledgerexporter.xposed.BillPageScripts
import dev.kurosu.ledgerexporter.xposed.HookUtils
import dev.kurosu.ledgerexporter.xposed.HostSession
import dev.kurosu.ledgerexporter.xposed.PageQueuePoller

/**
 * 支付宝账单采集适配器。
 *
 * 支付宝账单页是 Nebula / Ariver 的 H5 容器，数据出口有两条：
 * 1. 页面通过 `AlipayJSBridge.call('rpc', …)` 走 Native 的 mPaaS RPC —— 直接 Hook
 *    `H5RpcUtil.rpcCall`，按 `operationType` 过滤账单相关请求并取回响应字符串；
 * 2. 容器内的 `evaluateJavascript` —— 注入脚本包装 `AlipayJSBridge.call`、XHR 与 fetch，
 *    把命中的载荷与页面事件放入队列，由 [PageQueuePoller] 通过 evaluateJavascript 回调拉取。
 */
object AlipayHooker {

    private const val PLATFORM = "ALIPAY"

    /** 各版本支付宝里 RPC 入口的候选类名，命中任何一个即可。 */
    private val RPC_CLASSES = arrayOf(
        "com.alipay.mobile.nebulaappproxy.api.rpc.H5RpcUtil",
        "com.alipay.mobile.h5container.api.H5RpcUtil",
        "com.alipay.mobile.nebula.util.H5RpcUtil",
    )

    /** 账单容器 WebView 的候选类名，取自支付宝 APK 中实际存在的类。 */
    private val WEBVIEW_CLASSES = arrayOf(
        "com.alipay.mobile.nebulacore.web.H5WebView",
        "com.alipay.mobile.nebulacore.android.AndroidWebView",
        "com.alipay.mobile.nebulax.engine.webview.viewwarp.NXWebView",
        "com.alipay.android.h5container.uccore.UcWebView",
    )

    fun install(classLoader: ClassLoader) {
        RPC_CLASSES.forEach { hookRpcClass(it, classLoader) }
        WEBVIEW_CLASSES.forEach { hookWebViewClass(it, classLoader) }
    }

    private fun hookRpcClass(className: String, classLoader: ClassLoader) {
        HookUtils.hookAllMethodsWithRetry(className, classLoader, "rpcCall") { _, args, result ->
            runCatching {
                val operation = findOperationType(args) ?: return@hookAllMethodsWithRetry
                if (!HookUtils.isBillLikeOperation(operation)) return@hookAllMethodsWithRetry
                val payload = extractPayload(result) ?: return@hookAllMethodsWithRetry
                HostSession.onCapturedPayload(PLATFORM, "alipay_rpc", operation, payload)
                HostSession.onBillPageDetected(platformName = PLATFORM, evaluate = null, scroll = null)
            }.onFailure { HookUtils.logError("处理支付宝 rpcCall 失败", it) }
        }
    }

    private fun hookWebViewClass(className: String, classLoader: ClassLoader) {
        HookUtils.hookAllMethodsWithRetry(className, classLoader, "evaluateJavascript") { thisObject, args, _ ->
            runCatching {
                val script = args.firstOrNull() as? String ?: return@hookAllMethodsWithRetry
                if (isOwnScript(script)) return@hookAllMethodsWithRetry
                if (!looksLikeBillPage(script)) return@hookAllMethodsWithRetry
                attachSession(thisObject ?: return@hookAllMethodsWithRetry)
            }.onFailure { HookUtils.logError("处理支付宝 evaluateJavascript 失败", it) }
        }

        HookUtils.hookAllMethodsWithRetry(className, classLoader, "loadUrl") { thisObject, args, _ ->
            runCatching {
                val url = args.firstOrNull() as? String ?: return@hookAllMethodsWithRetry
                if (!isBillUrl(url)) return@hookAllMethodsWithRetry
                attachSession(thisObject ?: return@hookAllMethodsWithRetry)
            }.onFailure { HookUtils.logError("处理支付宝 loadUrl 失败", it) }
        }
    }

    private fun attachSession(webView: Any) {
        evaluate(webView, BillPageScripts.alipay())
        PageQueuePoller.attach(PLATFORM, webView) { script, callback ->
            evaluateForResult(webView, script, callback)
        }
        HostSession.onBillPageDetected(
            platformName = PLATFORM,
            evaluate = { script -> evaluate(webView, script) },
            scroll = { evaluate(webView, "window.__ledgerScrollNextPage && window.__ledgerScrollNextPage()") },
        )
    }

    private fun evaluate(webView: Any, script: String) {
        runCatching { HookUtils.callMethodSafely(webView, "evaluateJavascript", script, null) }
            .onFailure { HookUtils.logError("支付宝 WebView 执行脚本失败", it) }
    }

    private fun evaluateForResult(webView: Any, script: String, callback: (String) -> Unit) {
        runCatching {
            HookUtils.callMethodSafely(
                webView,
                "evaluateJavascript",
                script,
                ValueCallback<String> { value -> callback(value ?: "") },
            )
        }.onFailure { HookUtils.logError("支付宝 WebView 拉取脚本结果失败", it) }
    }

    private fun isOwnScript(script: String): Boolean =
        script.contains("__ledgerHooked") || script.contains("__ledgerScrollNextPage")

    private fun looksLikeBillPage(script: String): Boolean =
        script.contains("tradeNo=") ||
            script.contains("billList") ||
            script.contains("ALIPAYVIEWAPPEARED") ||
            script.contains("20000003")

    private fun isBillUrl(url: String): Boolean =
        url.contains("tradeNo=") || url.contains("billList") || url.contains("20000003")

    /**
     * `rpcCall` 的第一个字符串参数就是 operationType；请求体与 header 都是 JSON 文本，
     * 因此用「包含点号且不以 `{` / `<` 开头」来筛选。
     */
    private fun findOperationType(args: List<Any?>): String? = args
        .filterIsInstance<String>()
        .firstOrNull { candidate ->
            val text = candidate.trim()
            text.length in 8..120 && text.contains('.') && !text.startsWith("{") && !text.startsWith("<")
        }

    private fun extractPayload(result: Any?): String? {
        when (result) {
            null -> return null
            is String -> return result.takeIf { it.isNotBlank() }
        }
        (HookUtils.callMethodSafely(result, "getResponse") as? String)?.let { if (it.isNotBlank()) return it }
        HookUtils.getStringFieldSafely(result, "response")?.let { if (it.isNotBlank()) return it }
        return runCatching { result.toString() }.getOrNull()?.takeIf { it.length > 24 }
    }
}
