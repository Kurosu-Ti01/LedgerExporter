package com.kurosu.ledgerexporter.export

import com.kurosu.ledgerexporter.model.ParsedTransaction

/**
 * CSV 导出选项。
 *
 * @param includeBom 写入 UTF-8 BOM。Windows 版 Excel 在缺少 BOM 时会按本地代码页解码，中文会乱码。
 * @param guardLongNumbers 给超长纯数字单号前置制表符，避免 Excel 按科学计数法显示并丢失精度。
 */
data class CsvExportOptions(
    val includeBom: Boolean = true,
    val guardLongNumbers: Boolean = true,
)
