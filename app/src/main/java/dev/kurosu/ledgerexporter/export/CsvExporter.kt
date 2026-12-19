package dev.kurosu.ledgerexporter.export

import dev.kurosu.ledgerexporter.model.ParsedTransaction
import dev.kurosu.ledgerexporter.model.Platform
import dev.kurosu.ledgerexporter.model.TxDirection
import dev.kurosu.ledgerexporter.parser.AmountParser
import dev.kurosu.ledgerexporter.parser.TimeParser
import java.io.BufferedWriter
import java.io.OutputStream
import java.io.OutputStreamWriter

/**
 * 统一标准账单 CSV 生成器。
 *
 * 输出遵循 RFC 4180：字段含逗号、双引号或换行时整体加引号，内部双引号双写；
 * 行分隔符使用 CRLF，与 Excel / WPS 的默认行为一致。
 * 金额统一输出为正数，方向由「收支类型」列表达，与国内主流记账导入模板一致。
 */
object CsvExporter {

    val HEADER: List<String> = listOf(
        "交易时间",
        "来源平台",
        "收支类型",
        "金额",
        "交易对方",
        "商品说明",
        "支付方式",
        "交易状态",
        "分类",
        "平台单号",
        "商户单号",
        "备注",
    )

    private val LONG_NUMBER = Regex("^\\d{15,}$")
    private const val LINE_END = "\r\n"
    private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    /** 流式写出，供 SAF 打开的输出流直接使用。 */
    fun write(output: OutputStream, rows: List<ParsedTransaction>, options: CsvExportOptions = CsvExportOptions()) {
        if (options.includeBom) output.write(BOM)
        BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8)).use { writer ->
            writer.write(buildCsv(rows, options))
            writer.flush()
        }
    }

    fun toCsv(rows: List<ParsedTransaction>, options: CsvExportOptions = CsvExportOptions()): String =
        (if (options.includeBom) "\uFEFF" else "") + buildCsv(rows, options)

    private fun buildCsv(rows: List<ParsedTransaction>, options: CsvExportOptions): String {
        val builder = StringBuilder(64 + rows.size * 120)
        builder.append(HEADER.joinToString(",") { escape(it, options) }).append(LINE_END)
        for (row in rows) {
            builder.append(toLine(row, options)).append(LINE_END)
        }
        return builder.toString()
    }

    private fun toLine(tx: ParsedTransaction, options: CsvExportOptions): String = listOf(
        TimeParser.formatDateTime(tx.txTimeMillis),
        tx.platform.displayName,
        tx.direction.displayName,
        AmountParser.formatYuan(tx.amountCents),
        tx.counterparty,
        tx.itemTitle,
        tx.payMethod,
        tx.status,
        tx.category,
        tx.platformTxId,
        tx.merchantOrderId,
        tx.remark,
    ).joinToString(",") { escape(it, options) }

    private fun escape(field: String, options: CsvExportOptions): String {
        val guarded = if (options.guardLongNumbers && LONG_NUMBER.matches(field)) "\t$field" else field
        val needsQuote = guarded.any { it == ',' || it == '"' || it == '\r' || it == '\n' }
        if (!needsQuote) return guarded
        return '"' + guarded.replace("\"", "\"\"") + '"'
    }

    /** 便于界面上按平台/方向预览文件名。 */
    fun suggestedFileName(platform: Platform?, direction: TxDirection?, nowMillis: Long = System.currentTimeMillis()): String {
        val scope = platform?.displayName ?: "全部平台"
        val suffix = direction?.displayName?.let { "_$it" } ?: ""
        return "账单_${scope}$suffix${"_" + TimeParser.formatDate(nowMillis)}.csv"
    }
}
