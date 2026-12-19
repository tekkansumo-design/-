package com.tekkan.sedoriscanner

import kotlin.math.roundToInt

data class Profit(
    val sellUsd: Double,
    val sell: Int,          // eBay売値（円）
    val fees: Int,          // eBay手数料
    val ship: Int,          // 海外送料
    val cost: Int,          // 仕入れ値
    val costSource: String, // 入力 / 国内最安(ショップ名)
    val profit: Int
)

object ProfitCalc {
    /** 仕入れ値：入力があればそれ、なければ国内ショップの最安値 */
    fun cost(item: ScanItem, showNew: Boolean): Pair<Int, String>? {
        item.cost?.let { return it to "入力" }
        val offers = if (item.used || !showNew) item.res.usedOffers else item.res.newOffers
        val min = offers.filterNot { it.site.contains("Amazon", true) }.minByOrNull { it.price }
            ?: offers.minByOrNull { it.price }
        return min?.let { it.price to "国内最安(${it.site})" }
    }

    /** eBayで売れたときの利益 = eBay売値 − 手数料 − 送料 − 仕入れ値 */
    fun calc(item: ScanItem, p: Prefs): Profit? {
        val e = item.ebay ?: return null
        val usd = e.p25Usd ?: e.minUsd ?: return null
        val (cost, src) = cost(item, p.showNew) ?: return null
        val sell = (usd * p.usdJpy).roundToInt()
        val fees = (sell * p.ebayFeeRate / 100.0).roundToInt()
        val ship = p.shipping
        return Profit(usd, sell, fees, ship, cost, src, sell - fees - ship - cost)
    }
}
