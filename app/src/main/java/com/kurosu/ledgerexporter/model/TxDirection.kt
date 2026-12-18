package com.kurosu.ledgerexporter.model

/** 收支方向。金额本身始终以非负的分存储，方向由本枚举表达。 */
enum class TxDirection(val displayName: String) {
    EXPENSE("支出"),
    INCOME("收入"),
    NEUTRAL("不计收支"),
    ;

    companion object {
        fun fromName(name: String?): TxDirection =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: EXPENSE
    }
}
