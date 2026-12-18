package com.kurosu.ledgerexporter.parser

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 时间归一化。
 *
 * 账单中的时间字段可能是秒级时间戳、毫秒级时间戳、纯数字字符串或多种日期文本，
 * 统一换算成本地时区的毫秒时间戳。只使用 `SimpleDateFormat` / `Calendar`，
 * 避免 `java.time` 在低版本宿主进程中不可用。
 */
object TimeParser {

    /** 小于该值的数字视为秒级时间戳（约等于公元 5138 年之后才会达到毫秒级）。 */
    private const val SECONDS_UPPER_BOUND = 100_000_000_000L

    /** 可识别为时间戳的数值区间：1e8（约 1973 年，秒）到 ~1e13（约 2286 年，毫秒）。 */
    private const val EPOCH_LOW_BOUND = 100_000_000L
    private const val EPOCH_HIGH_BOUND = 9_999_999_999_999L

    private val PATTERNS = arrayOf(
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "yyyy-MM-dd",
        "yyyy/MM/dd HH:mm:ss",
        "yyyy/MM/dd HH:mm",
        "yyyy/MM/dd",
        "yyyyMMddHHmmss",
        "yyyyMMdd",
        "yyyy-MM-dd'T'HH:mm:ss.SSS",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy年MM月dd日 HH:mm:ss",
        "yyyy年MM月dd日 HH:mm",
        "yyyy年MM月dd日",
    )

    fun fromValue(value: Any?): Long? = when (value) {
        null -> null
        is Number -> normalizeEpoch(value.toLong())
        else -> fromText(value.toString())
    }

    fun fromText(raw: String?): Long? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.equals("null", ignoreCase = true)) return null

        // 只有 10~13 位的数字才当作时间戳：14 位的 20240102030405 是日期文本而不是毫秒。
        if (text.all { it.isDigit() }) {
            val value = text.toLongOrNull()
            if (value != null && isEpochLike(value)) return normalizeEpoch(value)
        } else {
            val asDouble = text.toDoubleOrNull()
            if (asDouble != null && asDouble % 1.0 == 0.0 && isEpochLike(asDouble.toLong())) {
                return normalizeEpoch(asDouble.toLong())
            }
        }

        for (pattern in PATTERNS) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.CHINA).apply { isLenient = false }.parse(text)
            }.getOrNull()
            if (parsed != null) return parsed.time
        }
        return null
    }

    private fun isEpochLike(value: Long): Boolean = value in EPOCH_LOW_BOUND..EPOCH_HIGH_BOUND

    private fun normalizeEpoch(value: Long): Long? = when {
        value <= 0L -> null
        value < SECONDS_UPPER_BOUND -> value * 1000L
        else -> value
    }

    fun formatDateTime(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date(millis))

    fun formatDate(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(millis))

    /** 以本地时区的自然日为基准，向前回溯 [months] 个月（[months] 为 0 表示当月 1 日）。 */
    fun startOfMonth(monthsBefore: Int, nowMillis: Long = System.currentTimeMillis()): Long =
        Calendar.getInstance(TimeZone.getDefault()).run {
            timeInMillis = nowMillis
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.MONTH, -monthsBefore)
            timeInMillis
        }
}
