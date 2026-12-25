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

    // Amazonのキーはバックアップ対象外の別ファイルに置く
    private val spAmazon = ctx.getSharedPreferences("spapi", Context.MODE_PRIVATE)
    private fun store(key: String) = if (key.startsWith("spapi")) spAmazon else sp

    fun getS(key: String, def: String): String = store(key).getString(key, null)?.takeIf { it.isNotBlank() } ?: def
    private fun getD(key: String, def: String): Double = getS(key, def).toDoubleOrNull() ?: def.toDouble()
    fun put(key: String, v: String) = store(key).edit().putString(key, v).apply()

    val ebayFeeRate get() = getD("ebayFeeRate", "16")
    val shipping get() = getD("shipping", "1500").toInt()
    val markProfit get() = getD("markProfit", "2000").toInt()
    val usdJpy get() = getD("usdJpy", "150")
    var showNew: Boolean
        get() = sp.getBoolean("showNew", false)
        set(v) = sp.edit().putBoolean("showNew", v).apply()
    val claudeApiKey get() = getS("claudeApiKey", "")
    val ebayClientId get() = getS("ebayClientId", "")
    val ebayClientSecret get() = getS("ebayClientSecret", "")
    val spapiClientId get() = getS("spapiClientId", "")
    val spapiClientSecret get() = getS("spapiClientSecret", "")
    val spapiRefreshToken get() = getS("spapiRefreshToken", "")

    companion object {
        val FIELDS = listOf(
            Field("markProfit", "★を付ける利益（円以上）", "2000"),
            Field("ebayFeeRate", "eBay手数料率（%・落札手数料＋海外手数料＋入金手数料など）", "16"),
            Field("shipping", "海外送料（円・1件あたり）", "1500"),
            Field("usdJpy", "ドル円レート", "150"),
            Field("ebayClientId", "eBay App ID（Client ID）", "", numeric = false),
            Field("ebayClientSecret", "eBay Cert ID（Client Secret）", "", numeric = false, secret = true),
            Field("spapiClientId", "Amazon SP-API クライアントID", "", numeric = false),
            Field("spapiClientSecret", "Amazon SP-API クライアントシークレット", "", numeric = false, secret = true),
            Field("spapiRefreshToken", "Amazon SP-API リフレッシュトークン", "", numeric = false, secret = true),
            Field("claudeApiKey", "Claude APIキー（英題作成用・空欄なら無料の手段）", "", numeric = false, secret = true)
        )
    }
}
