package com.kurosu.ledgerexporter.parser

import com.kurosu.ledgerexporter.model.ParsedTransaction

/**
 * 单个平台的账单解析器。
 *
 * 解析器只做「原始 JSON → 归一化交易」的纯函数转换，不读写数据库、不依赖 Android 框架，
 * 因此可以直接用 JVM 单元测试覆盖。
 */
interface BillParser {

    val platform: com.kurosu.ledgerexporter.model.Platform

    /**
     * @param source 采集来源标记，如 `wechat_xweb_userroll`
     * @param urlOrOp 命中的页面地址或 RPC operationType
     * @param json 原始载荷
     */
    fun parse(source: String, urlOrOp: String, json: String): List<ParsedTransaction>
}
