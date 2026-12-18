package com.kurosu.ledgerexporter.xposed

import android.app.Application
import android.app.Instrumentation
import com.kurosu.ledgerexporter.xposed.alipay.AlipayHooker
import com.kurosu.ledgerexporter.xposed.wechat.WeChatHooker
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LSPosed 模块入口，由 `META-INF/xposed/java_init.list` 指定。
 *
 * 现代 libxposed API 不再把模块注入自身进程：模块 App 通过框架服务判断激活状态与读写设置。
 * 这里只处理作用域内的宿主进程，在拿到真实的 `Application` 与 ClassLoader 后安装对应平台的采集适配器
 * （微信用 Tinker、支付宝用 Quinox，都需要拿应用自己的 ClassLoader 才能解析到业务类）。
 */
class HookEntry : XposedModule() {

    private var processName: String = ""

    /** 每个进程只安装一次，避免 Application 回调与延迟兜底重复 Hook。 */
    private val installed = AtomicBoolean(false)

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        processName = param.processName
        HookUtils.attach(this)
    }

    override fun onPackageReady(param: PackageReadyParam) {
        val packageName = param.packageName
        if (!HostTargets.isTargetProcess(packageName, processName)) return
        installWhenApplicationReady(packageName, param.classLoader)
    }

    private fun installWhenApplicationReady(packageName: String, classLoader: ClassLoader) {
        val installer: (ClassLoader) -> Unit = { appClassLoader ->
            if (installed.compareAndSet(false, true)) {
                runCatching {
                    HostSession.installActivityHooks()
                    when (packageName) {
                        HostTargets.WECHAT_PACKAGE -> WeChatHooker.install(appClassLoader)
                        HostTargets.ALIPAY_PACKAGE -> AlipayHooker.install(appClassLoader)
                    }
                    HookUtils.log("$processName 的账单采集适配器已就绪")
                }.onFailure { HookUtils.logError("安装账单采集适配器失败", it) }
            }
        }

        HookUtils.hookMethod(
            Instrumentation::class.java,
            "callApplicationOnCreate",
            { _, args, _ ->
                val application = args.firstOrNull() as? Application ?: return@hookMethod
                installer(application.classLoader ?: classLoader)
            },
            Application::class.java,
        )

        // 兜底：个别进程的 Application 早于本 Hook 创建完成，延迟后用框架提供的 ClassLoader 安装。
        Thread {
            runCatching { Thread.sleep(FALLBACK_DELAY_MILLIS) }
            installer(classLoader)
        }.apply { isDaemon = true }.start()
    }

    private companion object {
        const val FALLBACK_DELAY_MILLIS = 5_000L
    }
}
