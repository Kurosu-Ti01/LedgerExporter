package dev.kurosu.ledgerexporter

import android.app.Application
import android.os.Handler
import android.os.Looper
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 应用入口，设置页与 LSPosed 模块容器。
 *
 * 现代 libxposed API 不再把模块注入自身进程，模块 App 通过框架服务判断是否已激活。
 */
class LedgerApp : Application(), XposedServiceHelper.OnServiceListener {

    interface ServiceStateListener {
        fun onServiceStateChanged(service: XposedService?)
    }

    override fun onCreate() {
        super.onCreate()
        XposedServiceHelper.registerListener(this)
    }

    override fun onServiceBind(service: XposedService) {
        mService = service
        notifyServiceStateChanged(service)
    }

    override fun onServiceDied(service: XposedService) {
        if (mService === service) {
            mService = null
            notifyServiceStateChanged(null)
        }
    }

    companion object {
        @Volatile
        private var mService: XposedService? = null

        private val listeners = CopyOnWriteArraySet<ServiceStateListener>()
        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

        val isServiceBound: Boolean get() = mService != null

        fun addServiceStateListener(listener: ServiceStateListener, notifyImmediately: Boolean = false) {
            listeners.add(listener)
            if (notifyImmediately) {
                mainHandler.post {
                    if (listeners.contains(listener)) listener.onServiceStateChanged(mService)
                }
            }
        }

        fun removeServiceStateListener(listener: ServiceStateListener) {
            listeners.remove(listener)
        }

        private fun notifyServiceStateChanged(service: XposedService?) {
            mainHandler.post {
                for (listener in listeners) {
                    listener.onServiceStateChanged(service)
                }
            }
        }
    }
}
