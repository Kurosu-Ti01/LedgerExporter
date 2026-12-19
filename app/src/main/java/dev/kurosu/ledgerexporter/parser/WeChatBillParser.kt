package dev.kurosu.ledgerexporter.parser

import dev.kurosu.ledgerexporter.model.ParsedTransaction
import dev.kurosu.ledgerexporter.model.Platform
import org.json.JSONObject
import kotlin.math.abs

/**
 * 微信账单解析器。
 *
 * 覆盖两类载荷：
 * 1. 账单页 H5 的分页接口（`wx.tenpay.com/userroll/...`）返回的列表 JSON；
 * 2. `WeixinJSBridge` 的 `nativeWXPayCgiTunnel` 回包（转账、红包、付款等实时 CGI 结果）。
 *
 * 金额字段语义按平台约定固定：`total_fee` 一类是以「分」为单位的整数，
 * `fee` / `amount` 一类是以「元」为单位的文本，不做长度或小数位猜测。
 */
object WeChatBillParser : BillParser {

    override val platform: Platform = Platform.WECHAT

    private val ID_KEYS = arrayOf("transid", "transaction_id", "bill_id", "txid", "trade_no", "tradeNo")
    private val MERCHANT_ORDER_KEYS = arrayOf("mch_order_no", "merchant_order_no", "out_trade_no")
    private val CENTS_AMOUNT_KEYS = arrayOf("total_fee", "fee_amount")
    private val YUAN_AMOUNT_KEYS = arrayOf("fee", "amount", "money", "pay_amount", "total_amount", "refund_fee")
    private val TIME_KEYS = arrayOf("timestamp", "create_time", "time", "bill_time", "trans_time", "trade_time")
    private val COUNTERPARTY_KEYS = arrayOf(
        "counterparty", "opposite_name", "display_name", "shop_name", "merchant_name", "payee", "remark_name",
    )
    private val TITLE_KEYS = arrayOf("description", "title", "subject", "goods_name", "item_name", "product_name")
    private val STATUS_KEYS = arrayOf("status", "bill_status", "status_desc", "state")
    private val PAY_METHOD_KEYS = arrayOf("pay_method", "pay_method_name", "pay_type_name", "bank_name")
    private val CATEGORY_KEYS = arrayOf("category", "classify_type_desc", "bill_type_desc")
    private val DIRECTION_KEYS = arrayOf("direction", "inout_type", "income", "trade_state")
    private val REMARK_KEYS = arrayOf("remark", "memo")

    override fun parse(source: String, urlOrOp: String, json: String): List<ParsedTransaction> =
        JsonBillWalker.collect(json) { looksLikeBill(it) }.mapNotNull { toTransaction(it, source) }

    private fun looksLikeBill(obj: JSONObject): Boolean =
        JsonFields.has(obj, TIME_KEYS) && (JsonFields.has(obj, CENTS_AMOUNT_KEYS) || JsonFields.has(obj, YUAN_AMOUNT_KEYS))

    private fun toTransaction(obj: JSONObject, source: String): ParsedTransaction? {
        val txTime = TimeParser.fromValue(JsonFields.raw(obj, TIME_KEYS)) ?: return null

        val centsText = JsonFields.text(obj, CENTS_AMOUNT_KEYS)
        val yuanText = JsonFields.text(obj, YUAN_AMOUNT_KEYS)
        val amountCents = when {
            centsText.isNotEmpty() -> AmountParser.centsToCents(centsText)
            else -> AmountParser.yuanToCents(yuanText)
        } ?: return null

        val direction = DirectionResolver.resolve(
            explicit = JsonFields.text(obj, DIRECTION_KEYS),
            amountText = if (centsText.isNotEmpty()) centsText else yuanText,
        )

        return ParsedTransaction(
            platform = platform,
            txTimeMillis = txTime,
            direction = direction,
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
