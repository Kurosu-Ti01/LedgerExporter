package dev.kurosu.ledgerexporter.xposed

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * 通过 `evaluateJavascript` 回调整齐拉取页面脚本累积的事件与载荷。
 *
 * 支付宝/微信的 WebView 封装千差万别，直接 `addJavascriptInterface` 在部分宿主容器里拿不到对象；
 * 反过来 Java 调用 `evaluateJavascript` 的返回值回调在两端都稳定可用，因此页面脚本只把待上报内容
 * 放进 `window.__ledgerQueue`，由这里定时拉走并分发。
 */
object PageQueuePoller {

    private const val PULL_SCRIPT =
        "(function(){try{var q=window.__ledgerQueue||[];window.__ledgerQueue=[];return q;}catch(e){return [];}})()"

    private val main = Handler(Looper.getMainLooper())
    private val attached = WeakHashMap<Any, Boolean>()

    fun attach(
        platform: String,
        webView: Any,
        evaluateForResult: (String, (String) -> Unit) -> Unit,
    ) {
        synchronized(attached) {
            if (attached.containsKey(webView)) return
            attached[webView] = true
        }
        val reference = WeakReference(webView)
        val poll = object : Runnable {
            override fun run() {
                if (reference.get() == null) return
                runCatching {
                    evaluateForResult(PULL_SCRIPT) { raw ->
                        main.post { handle(platform, raw) }
                    }
                }.onFailure { HookUtils.logError("拉取页面队列失败", it) }
                main.postDelayed(this, POLL_INTERVAL_MILLIS)
            }
        }
        main.post(poll)
    }

    private fun handle(platform: String, raw: String?) {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text == "[]" || text == "null") return
        runCatching {
            val body = if (text.startsWith("\"")) {
                (JSONTokener(text).nextValue() as? String).orEmpty()
            } else {
                text
            }
            if (body.isBlank() || body == "[]") return
            val queue = JSONArray(body)
            for (i in 0 until queue.length()) {
                val item = queue.optJSONObject(i) ?: continue
                when (item.optString("type")) {
                    "payload" -> {
                        val payload = item.optString("payload")
                        if (payload.isNotBlank()) {
                            HostSession.onCapturedPayload(
                                platformName = platform,
                                source = item.optString("source"),
                                urlOrOp = item.optString("urlOrOp"),
                                payload = payload,
                            )
                        }
                    }
                    "ui" -> HostSession.onUiEvent(
                        event = item.optString("event"),
                        data = item.optJSONObject("data")?.toString() ?: "{}",
                    )
                    "page" -> HostSession.onPageInfo(
                        url = item.optString("url"),
                        title = item.optString("title"),
                        text = item.optString("text"),
                    )
                }
            }
        }.onFailure { HookUtils.logError("解析页面队列失败: ${text.take(120)}", it) }
    }

    private const val POLL_INTERVAL_MILLIS = 450L
}
