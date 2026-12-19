package dev.kurosu.ledgerexporter.xposed

/**
 * 目标宿主进程白名单。
 *
 * 微信与支付宝都会在多个子进程中重复加载 `Application`，账单页 WebView 与推送进程通常分开。
 * 只保留可能承载账单页面的进程，避免给推送、沙箱等无关进程增加开销。
 */
object HostTargets {

    const val WECHAT_PACKAGE = "com.tencent.mm"
    const val ALIPAY_PACKAGE = "com.eg.android.AlipayGphone"

    private val wechatProcesses = setOf("com.tencent.mm", "com.tencent.mm:tools", "com.tencent.mm:toolsmp")

    fun isTargetProcess(packageName: String, processName: String): Boolean = when (packageName) {
        WECHAT_PACKAGE -> processName in wechatProcesses
        ALIPAY_PACKAGE -> processName == ALIPAY_PACKAGE || processName.startsWith("$ALIPAY_PACKAGE:lite")
        else -> false
    }
}
