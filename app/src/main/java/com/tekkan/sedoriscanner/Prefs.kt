package com.tekkan.sedoriscanner

import android.content.Context

data class Field(
    val key: String,
    val label: String,
    val def: String,
    val numeric: Boolean = true,
    val secret: Boolean = false
)

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun getS(key: String, def: String): String = sp.getString(key, null)?.takeIf { it.isNotBlank() } ?: def
    private fun getD(key: String, def: String): Double = getS(key, def).toDoubleOrNull() ?: def.toDouble()
    fun put(key: String, v: String) = sp.edit().putString(key, v).apply()

    val feeRate get() = getD("feeRate", "15")
    val closingFee get() = getD("closingFee", "80").toInt()
    val fbaFee get() = getD("fbaFee", "290").toInt()
    val inboundCost get() = getD("inboundCost", "50").toInt()
    val markProfit get() = getD("markProfit", "2000").toInt()
    val minProfit get() = getD("minProfit", "300").toInt()
    val minRoi get() = getD("minRoi", "20")
    val usdJpy get() = getD("usdJpy", "150")
    var showNew: Boolean
        get() = sp.getBoolean("showNew", false)
        set(v) = sp.edit().putBoolean("showNew", v).apply()
    val claudeApiKey get() = getS("claudeApiKey", "")
    val ebayClientId get() = getS("ebayClientId", "")
    val ebayClientSecret get() = getS("ebayClientSecret", "")

    companion object {
        val FIELDS = listOf(
            Field("feeRate", "販売手数料率（%）", "15"),
            Field("closingFee", "カテゴリー成約料（円・本/CD/DVD等）", "80"),
            Field("fbaFee", "FBA配送代行手数料（円）", "290"),
            Field("inboundCost", "納品送料など1点あたり経費（円）", "50"),
            Field("markProfit", "★を付ける利益（円以上）", "2000"),
            Field("minProfit", "仕入れ上限の計算に使う最低利益（円）", "300"),
            Field("minRoi", "OK判定の最低ROI（%）", "20"),
            Field("usdJpy", "ドル円レート", "150"),
            Field("ebayClientId", "eBay App ID（Client ID）", "", numeric = false),
            Field("ebayClientSecret", "eBay Cert ID（Client Secret）", "", numeric = false, secret = true),
            Field("claudeApiKey", "Claude APIキー（英題作成用・空欄なら無料の手段）", "", numeric = false, secret = true)
        )
    }
}
