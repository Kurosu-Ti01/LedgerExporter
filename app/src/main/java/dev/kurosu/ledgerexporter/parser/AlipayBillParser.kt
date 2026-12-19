package dev.kurosu.ledgerexporter.parser

import dev.kurosu.ledgerexporter.model.ParsedTransaction
import dev.kurosu.ledgerexporter.model.Platform
import org.json.JSONObject
import kotlin.math.abs

/**
 * 支付宝账单解析器。
 *
 * 覆盖两类载荷：
 * 1. 账单页 H5 通过 `AlipayJSBridge.call('rpc', …)` 取得的列表/详情 RPC 结果
 *    （`operationType` 含 `bill` / `trade` / `consume` 等关键字）；
 * 2. `SyncMessage` 同步消息中携带的交易通知。
 *
 * 支付宝的金额文本统一以「元」为单位，方向由 `-` / `+` 前缀表达。
 */
object AlipayBillParser : BillParser {

    override val platform: Platform = Platform.ALIPAY

    private val ID_KEYS = arrayOf("bizInNo", "tradeNo", "alipayOrderNo", "orderNo", "bizInNoStr")
    private val MERCHANT_ORDER_KEYS = arrayOf("merchantOrderNo", "outBizNo", "mchOrderNo", "merchantOrderId")
    private val AMOUNT_KEYS = arrayOf("consumeFee", "money", "amount", "amountText", "tradeAmount", "totalAmount")
    private val TIME_KEYS = arrayOf(
        "gmtCreate", "bizTime", "tradeTime", "createTime", "time", "gmtCreateStr", "tradeTimeStr",
    )
    private val COUNTERPARTY_KEYS = arrayOf(
        "oppositeName", "counterparty", "merchantName", "payeeName", "otherSideName", "payeeRealName",
    )
    private val TITLE_KEYS = arrayOf(
        "consumeTitle", "title", "subject", "goodsName", "orderTitle", "bizTypeDesc", "bizSubTypeDesc",
    )
    private val STATUS_KEYS = arrayOf("consumeStatus", "bizStateDesc", "status", "stateDesc")
    private val CATEGORY_KEYS = arrayOf("categoryName", "categoryTitle", "bizCategoryName", "category")
    private val PAY_METHOD_KEYS = arrayOf("fundTool", "payMethod", "payChannel", "fundToolName")
    private val DIRECTION_KEYS = arrayOf("direction", "fundDirection", "inout", "income", "fundFlow")
    private val REMARK_KEYS = arrayOf("remark", "memo", "tradeMemo")

    override fun parse(source: String, urlOrOp: String, json: String): List<ParsedTransaction> =
        JsonBillWalker.collect(json) { looksLikeBill(it) }.mapNotNull { toTransaction(it, source) }

    private fun looksLikeBill(obj: JSONObject): Boolean =
        JsonFields.has(obj, TIME_KEYS) && JsonFields.has(obj, AMOUNT_KEYS)

    private fun toTransaction(obj: JSONObject, source: String): ParsedTransaction? {
        val txTime = TimeParser.fromValue(JsonFields.raw(obj, TIME_KEYS)) ?: return null
        val amountText = JsonFields.text(obj, AMOUNT_KEYS)
        val amountCents = AmountParser.yuanToCents(amountText) ?: return null

        return ParsedTransaction(
            platform = platform,
            txTimeMillis = txTime,
            direction = DirectionResolver.resolve(
                explicit = JsonFields.text(obj, DIRECTION_KEYS),
                amountText = amountText,
            ),
            amountCents = abs(amountCents),
            counterparty = JsonFields.text(obj, COUNTERPARTY_KEYS),
            itemTitle = JsonFields.text(obj, TITLE_KEYS),
            payMethod = JsonFields.text(obj, PAY_METHOD_KEYS),
            status = JsonFields.text(obj, STATUS_KEYS),
            category = JsonFields.text(obj, CATEGORY_KEYS),
            platformTxId = JsonFields.text(obj, ID_KEYS),
            merchantOrderId = JsonFields.text(obj, MERCHANT_ORDER_KEYS),
            remark = JsonFields.text(obj, REMARK_KEYS),
            rawSource = source,
        )
    }
}
