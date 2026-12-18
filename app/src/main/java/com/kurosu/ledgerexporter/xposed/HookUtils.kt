package com.kurosu.ledgerexporter.xposed

import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.lang.reflect.Method

typealias AfterHook = (thisObject: Any?, args: List<Any?>, result: Any?) -> Unit

/**
 * 宿主进程中执行反射与 Hook 的安全封装。
 *
 * 基于 libxposed 现代 API：所有 Hook 都通过模块入口实例（[XposedModule]）注册，
 * 拦截器默认使用 PROTECTIVE 异常模式，任何一次失败都只记录日志，绝不让异常穿透到被注入的应用。
 */
object HookUtils {

    private const val TAG = "LedgerExporter"

    private var framework: XposedInterface? = null

    fun attach(module: XposedModule) {
        framework = module
    }

    fun log(message: String) {
        framework?.log(Log.INFO, TAG, message) ?: Log.i(TAG, message)
    }

    fun logError(message: String, throwable: Throwable) {
        framework?.log(Log.ERROR, TAG, message, throwable) ?: Log.e(TAG, message, throwable)
    }

    fun findClassIfExists(name: String, classLoader: ClassLoader): Class<*>? =
        runCatching { Class.forName(name, false, classLoader) }.getOrNull()

    fun hookAllMethods(
        className: String,
        classLoader: ClassLoader,
        methodName: String,
        onAfter: AfterHook,
    ): Boolean {
        val clazz = findClassIfExists(className, classLoader) ?: run {
            log("未找到类 $className，跳过 $methodName")
            return false
        }
        return hookResolved(clazz, methodName, onAfter)
    }

    /**
     * 类暂时解析不到时在后台延迟重试。
     *
     * 支付宝的 H5 容器类在 `Application` 刚创建时可能还在子 ClassLoader 里没就绪，
     * 一次性查找失败并不代表永远不存在，所以给几次递增间隔的重试。
     */
    fun hookAllMethodsWithRetry(
        className: String,
        classLoader: ClassLoader,
        methodName: String,
        onAfter: AfterHook,
    ): Boolean {
        findClassIfExists(className, classLoader)?.let { return hookResolved(it, methodName, onAfter) }
        log("类 $className 暂不可用，稍后重试 Hook $methodName")
        scheduleRetry(className, classLoader, methodName, onAfter, 0)
        return false
    }

    private fun scheduleRetry(
        className: String,
        classLoader: ClassLoader,
        methodName: String,
        onAfter: AfterHook,
        attempt: Int,
    ) {
        if (attempt >= RETRY_DELAYS_MILLIS.size) {
            log("类 $className 仍未加载，放弃 Hook $methodName")
            return
        }
        Thread {
            runCatching { Thread.sleep(RETRY_DELAYS_MILLIS[attempt]) }
            val clazz = findClassIfExists(className, classLoader)
            if (clazz == null || !hookResolved(clazz, methodName, onAfter)) {
                scheduleRetry(className, classLoader, methodName, onAfter, attempt + 1)
            }
        }.apply { isDaemon = true }.start()
    }

    private fun hookResolved(clazz: Class<*>, methodName: String, onAfter: AfterHook): Boolean =
        runCatching {
            val methods = clazz.declaredMethods.filter { it.name == methodName }
            val count = methods.count { hookAfter(it, onAfter) }
            if (count > 0) log("已 Hook ${clazz.name}#$methodName（$count 个重载）")
            count > 0
        }.getOrElse {
            logError("Hook ${clazz.name}#$methodName 失败", it)
            false
        }

    fun hookAllMethods(
        clazz: Class<*>,
        methodName: String,
        onAfter: AfterHook,
    ): Boolean = hookResolved(clazz, methodName, onAfter)

    fun hookMethod(
        clazz: Class<*>,
        methodName: String,
        onAfter: AfterHook,
        vararg parameterTypes: Class<*>,
    ): Boolean = runCatching {
        val method = findDeclaredMethod(clazz, methodName, parameterTypes)
        if (method == null) {
            log("未找到方法 ${clazz.name}#$methodName(${parameterTypes.joinToString { it.simpleName }})")
            return false
        }
        val hooked = hookAfter(method, onAfter)
        if (hooked) log("已 Hook ${clazz.name}#$methodName")
        hooked
    }.getOrElse {
        logError("Hook ${clazz.name}#$methodName 失败", it)
        false
    }

    private fun hookAfter(method: Method, onAfter: AfterHook): Boolean {
        val xposed = framework ?: run {
            log("框架未就绪，无法 Hook ${method.declaringClass.name}#${method.name}")
            return false
        }
        return runCatching {
            method.isAccessible = true
            xposed.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        onAfter(chain.thisObject, chain.args, result)
                    }.onFailure { logError("处理 ${method.declaringClass.name}#${method.name} 回调失败", it) }
                    result
                }
            true
        }.getOrElse {
            logError("Hook ${method.declaringClass.name}#${method.name} 失败", it)
            false
        }
    }

    private fun findDeclaredMethod(clazz: Class<*>, name: String, parameterTypes: Array<out Class<*>>): Method? {
        var current: Class<*>? = clazz
        while (current != null) {
            runCatching {
                return current.getDeclaredMethod(name, *parameterTypes)
            }
            current = current.superclass
        }
        return null
    }

    fun callMethodSafely(target: Any, methodName: String, vararg args: Any?): Any? =
        runCatching {
            val method = findMethodForArgs(target.javaClass, methodName, args) ?: return null
            method.isAccessible = true
            method.invoke(target, *args)
        }.getOrNull()

    private fun findMethodForArgs(clazz: Class<*>, name: String, args: Array<out Any?>): Method? {
        var current: Class<*>? = clazz
        while (current != null) {
            current.declaredMethods.firstOrNull { method ->
                method.name == name &&
                    method.parameterCount == args.size &&
                    method.parameterTypes.indices.all { index -> isArgCompatible(method.parameterTypes[index], args[index]) }
            }?.let { return it }
            current = current.superclass
        }
        return null
    }

    private fun isArgCompatible(parameterType: Class<*>, arg: Any?): Boolean {
        if (arg == null) return !parameterType.isPrimitive
        val boxed = boxedTypeOf(parameterType)
        return parameterType.isInstance(arg) || boxed?.isInstance(arg) == true
    }

    private fun boxedTypeOf(type: Class<*>): Class<*>? = when (type) {
        Int::class.javaPrimitiveType -> java.lang.Integer::class.java
        Boolean::class.javaPrimitiveType -> java.lang.Boolean::class.java
        Long::class.javaPrimitiveType -> java.lang.Long::class.java
        Float::class.javaPrimitiveType -> java.lang.Float::class.java
        Double::class.javaPrimitiveType -> java.lang.Double::class.java
        Short::class.javaPrimitiveType -> java.lang.Short::class.java
        Byte::class.javaPrimitiveType -> java.lang.Byte::class.java
        Char::class.javaPrimitiveType -> java.lang.Character::class.java
        else -> null
    }

    fun getStringFieldSafely(target: Any, fieldName: String): String? =
        runCatching {
            val field = findField(target.javaClass, fieldName) ?: return null
            field.isAccessible = true
            field.get(target) as? String
        }.getOrNull()

    private fun findField(clazz: Class<*>, fieldName: String): Field? {
        var current: Class<*>? = clazz
        while (current != null) {
            runCatching {
                return current.getDeclaredField(fieldName)
            }
            current = current.superclass
        }
        return null
    }

    /** 只放行账单相关的 RPC operationType，避免把支付宝的全部 RPC 流量都截下来。 */
    fun isBillLikeOperation(operation: String): Boolean {
        if (operation.isBlank()) return false
        val lower = operation.lowercase()
        return BILL_OPERATION_KEYWORDS.any { lower.contains(it) }
    }

    private val BILL_OPERATION_KEYWORDS = arrayOf(
        "bill", "trade", "consume", "querybill",
    )

    /** 支付宝 H5 容器类可能晚于 Application 创建才可解析，重试间隔递增。 */
    private val RETRY_DELAYS_MILLIS = longArrayOf(3_000L, 8_000L, 20_000L, 45_000L)
}
