package dev.kurosu.ledgerexporter.parser

import dev.kurosu.ledgerexporter.model.ParsedTransaction

/**
 * 按平台路由到具体解析器。
 *
 * 平台信息由宿主侧采集器在载荷中标明，这里不做跨平台试探，避免把支付宝的
 * 「分/元」误判成微信的口径。
 */
object ParserRegistry {

    private val parsers: List<BillParser> = listOf(WeChatBillParser, AlipayBillParser)

    fun parserFor(platformName: String): BillParser? =
        parsers.firstOrNull { it.platform.name.equals(platformName, ignoreCase = true) }

    fun parse(platformName: String, source: String, urlOrOp: String, json: String): List<ParsedTransaction> =
        parserFor(platformName)?.parse(source, urlOrOp, json).orEmpty()
}
