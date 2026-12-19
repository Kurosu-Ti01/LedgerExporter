package dev.kurosu.ledgerexporter.xposed

import android.os.Handler
import android.os.Looper
import kotlin.random.Random

/**
 * 拟人化的自动翻页控制器。
 *
 * 不主动调用接口，而是让页面自己平滑滚动到底，由宿主 App 发起合法的分页请求；
 * 每页之间保留随机间隔，并在四种情况下自动停机：
 * 已抓到起始日期之前、平台告知没有下一页、连续多页没有新数据、用户手动停止。
 */
class AutoPagerController(
    private val scrollPage: () -> Unit,
    private val onStatus: (String) -> Unit,
    private val onFinished: (String) -> Unit,
) {

    enum class State { IDLE, RUNNING, FINISHED }

    private val main = Handler(Looper.getMainLooper())

    var state: State = State.IDLE
        private set

    private var cutoffMillis = 0L
    private var emptyPages = 0
    private var pageIndex = 0

    private val tick = object : Runnable {
        override fun run() {
            if (state != State.RUNNING) return
            pageIndex++
            if (pageIndex > MAX_PAGES) {
                stop("已翻到底")
                return
            }
            runCatching { scrollPage() }.onFailure { HookUtils.logError("滚动翻页失败", it) }
            main.postDelayed(this, nextDelayMillis())
        }
    }

    /** 早于该时间戳的账单已经出现在页面上，说明抓取到位，可以停。 */
    fun setCutoff(millis: Long) {
        cutoffMillis = millis
    }

    fun start() {
        if (state == State.RUNNING) return
        state = State.RUNNING
        emptyPages = 0
        pageIndex = 0
        onStatus("正在翻页抓取…")
        main.removeCallbacks(tick)
        main.postDelayed(tick, FIRST_SCROLL_DELAY_MILLIS)
    }

    fun stop(reason: String) {
        main.removeCallbacks(tick)
        if (state == State.FINISHED) return
        state = State.FINISHED
        onFinished(reason)
    }

    /** 由采集服务端回执驱动，只在运行态参与熔断判断。 */
    fun onServerResponse(insertedCount: Int, earliestTxMillis: Long, hasMore: Boolean) {
        if (state != State.RUNNING) return
        emptyPages = if (insertedCount == 0) emptyPages + 1 else 0
        when {
            cutoffMillis > 0L && earliestTxMillis in 1..cutoffMillis -> stop("已抓到起始日期")
            !hasMore -> stop("已到账单末尾")
            emptyPages >= MAX_EMPTY_PAGES -> stop("连续 $MAX_EMPTY_PAGES 页没有新数据")
        }
    }

    private fun nextDelayMillis(): Long = MIN_DELAY_MILLIS + Random.nextLong(DELAY_JITTER_MILLIS)

    private companion object {
        const val FIRST_SCROLL_DELAY_MILLIS = 800L
        const val MIN_DELAY_MILLIS = 1_500L
        const val DELAY_JITTER_MILLIS = 1_300L
        const val MAX_EMPTY_PAGES = 3
        const val MAX_PAGES = 400
    }
}
