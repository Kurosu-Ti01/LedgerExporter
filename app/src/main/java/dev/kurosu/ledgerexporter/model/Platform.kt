package dev.kurosu.ledgerexporter.model

/** 支持采集账单的来源平台。 */
enum class Platform(val displayName: String) {
    WECHAT("微信"),
    ALIPAY("支付宝"),
    OTHER("其他"),
    ;

    companion object {
        fun fromName(name: String?): Platform =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: OTHER
    }
}
