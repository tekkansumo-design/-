package com.tekkan.sedoriscanner

import kotlin.math.roundToInt

data class Profit(
    val sell: Int,
    val source: String,
    val fees: Int,
    val profit: Int,
    val roi: Double?,
    val hasCost: Boolean,
    val ok: Boolean
)

object ProfitCalc {
    /**
     * 売値 = 指定コンディションのAmazon価格（なければ全ショップ最安値）。
     * 手数料 = 売値×手数料率 + 成約料 + FBA手数料 + 1点経費。
     */
    fun calc(res: MnResult, used: Boolean, cost: Int?, p: Prefs): Profit? {
        val offers = if (used) res.usedOffers else res.newOffers
        val amazon = offers.firstOrNull { it.site.contains("Amazon", ignoreCase = true) }
        val base = amazon ?: offers.minByOrNull { it.price } ?: return null
        val sell = base.price
        val fees = (sell * p.feeRate / 100.0).roundToInt() + p.closingFee + p.fbaFee + p.inboundCost
        val c = cost ?: 0
        val profit = sell - fees - c
        val roi = if (cost != null && cost > 0) profit * 100.0 / cost else null
        val ok = cost != null && profit >= p.minProfit && (roi == null || roi >= p.minRoi)
        val source = if (amazon != null) "Amazon" else "${base.site}（Amazon在庫なし）"
        return Profit(sell, source, fees, profit, roi, cost != null, ok)
    }
}
