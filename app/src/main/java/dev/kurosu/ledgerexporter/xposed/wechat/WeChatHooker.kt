package dev.kurosu.ledgerexporter.xposed.wechat

import android.webkit.ValueCallback
import dev.kurosu.ledgerexporter.xposed.BillPageScripts
import dev.kurosu.ledgerexporter.xposed.HookUtils
import dev.kurosu.ledgerexporter.xposed.HostSession
import dev.kurosu.ledgerexporter.xposed.PageQueuePoller
import org.json.JSONObject

/**
 * 微信账单采集适配器。
 *
 * 微信「钱包 → 账单」由 XWeb 内核承载，数据有两条出口，都从 Java 层介入：
 * 1. `WeixinJSBridge` 的 CGI 回包 —— 通过 `evaluateJavascript` 的脚本文本拿到
 *    `nativeWXPayCgiTunnel` 的 `respbuf`（转账、红包、付款等）；
 * 2. 页面 H5 的分页接口 —— 注入脚本拦截 `XMLHttpRequest` / `fetch`，拿到账单列表 JSON。
 *
 * 两条路径都不主动发请求，只做旁路拷贝。
 */
object WeChatHooker {

    private const val PLATFORM = "WECHAT"
    private const val WEBVIEW_CLASS = "com.tencent.xweb.WebView"

    fun install(classLoader: ClassLoader) {
        HookUtils.hookAllMethods(WEBVIEW_CLASS, classLoader, "evaluateJavascript") { thisObject, args, _ ->
            runCatching {
                val script = args.firstOrNull() as? String ?: return@hookAllMethods
                if (isOwnScript(script)) return@hookAllMethods
                if (!looksLikeBillPayload(script)) return@hookAllMethods
                val webView = thisObject ?: return@hookAllMethods
                attachSession(webView)
                if (script.contains("nativeWXPayCgiTunnel")) {
                    extractCgiPayload(script)?.let {
                        HostSession.onCapturedPayload(PLATFORM, "wechat_cgi_tunnel", "nativeWXPayCgiTunnel", it)
                    }
                }
            }.onFailure { HookUtils.logError("处理微信 evaluateJavascript 失败", it) }
        }

        HookUtils.hookAllMethods(WEBVIEW_CLASS, classLoader, "loadUrl") { thisObject, args, _ ->
            runCatching {
                val url = args.firstOrNull() as? String ?: return@hookAllMethods
                if (!isBillUrl(url)) return@hookAllMethods
                attachSession(thisObject ?: return@hookAllMethods)
            }.onFailure { HookUtils.logError("处理微信 loadUrl 失败", it) }
        }
    }

    private fun attachSession(webView: Any) {
        evaluate(webView, BillPageScripts.wechat())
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
            .onFailure { HookUtils.logError("微信 WebView 执行脚本失败", it) }
    }

    private fun evaluateForResult(webView: Any, script: String, callback: (String) -> Unit) {
        runCatching {
            HookUtils.callMethodSafely(
                webView,
                "evaluateJavascript",
                script,
                ValueCallback<String> { value -> callback(value ?: "") },
            )
        }.onFailure { HookUtils.logError("微信 WebView 拉取脚本结果失败", it) }
    }

    /** 我们自己注入的脚本不能再触发注入，否则会无限递归。 */
    private fun isOwnScript(script: String): Boolean =
        script.contains("__ledgerHooked") || script.contains("__ledgerScrollNextPage")

    private fun looksLikeBillPayload(text: String): Boolean =
        text.contains("nativeWXPayCgiTunnel") ||
            text.contains("userroll") ||
            text.contains("bill_list") ||
            text.contains("wx.tenpay")

    private fun isBillUrl(url: String): Boolean =
        url.contains("wx.tenpay.com") || url.contains("userroll") || url.contains("/bill")

    /**
     * 从 `WeixinJSBridge._handleMessageFromWeixin({…})` 脚本文本里取出 CGI 明文回包。
     */
    private fun extractCgiPayload(script: String): String? {
        val start = script.indexOf('{')
        if (start < 0) return null
        val json = extractBalancedObject(script, start) ?: return null
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return json
        val message = root.optJSONObject("__json_message") ?: root
        val params = message.optJSONObject("__params") ?: message
        val response = params.optString("respbuf")
        return if (response.isNotBlank()) response else json
    }

    private fun extractBalancedObject(text: String, startIndex: Int): String? {
        var depth = 0
        var inString = false
        var escaped = false
        for (index in startIndex until text.length) {
            val char = text[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                continue
            }
            when (char) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(startIndex, index + 1)
                }
            }
        }
        return null
    }
}
