package com.tekkan.sedoriscanner

data class ShopOffer(
    val site: String,
    val sellers: Int?,   // 出品数（"-" のショップは null）
    val price: Int,      // 税込
    val shipping: String
)

data class MnResult(
    val title: String,
    val asin: String?,
    val jan: String?,
    val rank: Int?,
    val category: String?,
    val imageUrl: String?,
    val newOffers: List<ShopOffer>,
    val usedOffers: List<ShopOffer>,
    val complete: Boolean
)

/**
 * モノサーチ商品ページの表示テキスト(innerText)を解析する。
 * DOMのクラス名ではなく画面に見える文字で解析するので、デザイン変更に比較的強い。
 */
object MnParser {
    const val TITLE_MARK = "@@MN_TITLE_END@@"
    const val IMG_MARK = "@@MN_IMG@@"

    private val PRICE = Regex("^([\\d,]+)円$")
    private val SELLERS = Regex("^(-|\\d+)$")
    private val ASIN = Regex("ASIN:\\s*([A-Z0-9]{10})")
    private val JAN = Regex("JAN:\\s*(\\d{8,13})")
    private val RANK = Regex("ランキング:?\\s*([\\d,]+)\\s*位")
    private val PROGRESS = Regex("価格の取得\\s*(\\d+)\\s*/\\s*(\\d+)")

    fun parse(fullText: String): MnResult {
        val docTitle = fullText.substringBefore(TITLE_MARK).trim()
        val imageUrl = fullText.substringAfter(IMG_MARK, "").trim().takeIf { it.startsWith("http") }
            ?.replace(Regex("\\._[A-Z]{2}\\d+_\\."), "._SL500_.") // 大きめの画像に
        val body = fullText.substringAfter(TITLE_MARK, fullText).substringBefore(IMG_MARK)
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val joined = lines.joinToString(" ")

        val title = docTitle.substringBefore(" の最安値").substringBefore(" | モノサーチ").trim()

        val iNew = lines.indexOfFirst { it.startsWith("新品在庫") }
        val iUsed = lines.indexOfFirst { it.startsWith("中古在庫") }
        val iEnd = lines.indexOfFirst { it.startsWith("フリマ・オークション") }.let { if (it < 0) lines.size else it }

        val newOffers = if (iNew >= 0) parseSection(lines.subList(iNew + 1, if (iUsed > iNew) iUsed else iEnd)) else emptyList()
        val usedOffers = if (iUsed >= 0 && iUsed < iEnd) parseSection(lines.subList(iUsed + 1, iEnd)) else emptyList()

        val p = PROGRESS.find(joined)
        return MnResult(
            title = title,
            asin = ASIN.find(joined)?.groupValues?.get(1),
            jan = JAN.find(joined)?.groupValues?.get(1),
            imageUrl = imageUrl,
            category = lines.indexOf("種類").takeIf { it >= 0 }?.let { lines.getOrNull(it + 1) },
            rank = RANK.find(joined)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull(),
            newOffers = newOffers,
            usedOffers = usedOffers,
            complete = p != null && p.groupValues[1] == p.groupValues[2]
        )
    }

    /** 「在庫あり」の表だけ読む（「在庫なし」以降は無視） */
    private fun parseSection(sec: List<String>): List<ShopOffer> {
        val stop = sec.indexOfFirst { it == "在庫なし" }.let { if (it < 0) sec.size else it }
        val s = sec.subList(0, stop)
        val out = mutableListOf<ShopOffer>()
        var i = 0
        while (i + 2 < s.size) {
            val pm = PRICE.find(s[i + 2])
            if (SELLERS.matches(s[i + 1]) && pm != null && !s[i].endsWith("件")) {
                val price = pm.groupValues[1].replace(",", "").toInt()
                val shipping = s.getOrNull(i + 4) ?: ""
                out += ShopOffer(s[i], s[i + 1].toIntOrNull(), price, shipping)
                i += 5
            } else {
                i++
            }
        }
        return out.sortedBy { it.price }
    }
}
