package com.tekkan.sedoriscanner

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var scraper: MnScraper
    private lateinit var bookoff: BookoffLookup

    private lateinit var etCode: EditText
    private lateinit var etCost: EditText
    private lateinit var rgCondition: RadioGroup
    private lateinit var rbNew: RadioButton
    private lateinit var progress: ProgressBar
    private lateinit var tvStatus: TextView
    private lateinit var tvCount: TextView
    private lateinit var listBox: LinearLayout

    private lateinit var items: MutableList<ScanItem>
    private var busy = false

    // 詳細を開いたときの取得結果（同じ商品を開き直してもAPIを再度呼ばない）
    private val englishCache = HashMap<String, String>()
    private val imageCache = HashMap<String, ByteArray>()

    private val timeFmt = SimpleDateFormat("M/d HH:mm", Locale.JAPAN)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        scraper = MnScraper(findViewById<WebView>(R.id.hiddenWebView))
        bookoff = BookoffLookup(findViewById<WebView>(R.id.hiddenWebView))
        items = ItemStore.load(this)

        etCode = findViewById(R.id.etCode)
        etCost = findViewById(R.id.etCost)
        rgCondition = findViewById(R.id.rgCondition)
        rbNew = findViewById(R.id.rbNew)
        progress = findViewById(R.id.progress)
        tvStatus = findViewById(R.id.tvStatus)
        tvCount = findViewById(R.id.tvCount)
        listBox = findViewById(R.id.listBox)

        applyShowNew()

        findViewById<Button>(R.id.btnScan).setOnClickListener { scan() }
        findViewById<Button>(R.id.btnSearch).setOnClickListener { search(etCode.text.toString()) }
        findViewById<Button>(R.id.btnSettings).setOnClickListener { showSettings() }
        findViewById<Button>(R.id.btnClear).setOnClickListener { confirmClear() }
        etCode.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { search(etCode.text.toString()); true } else false
        }

        renderList()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun isUsed() = !prefs.showNew || rgCondition.checkedRadioButtonId == R.id.rbUsed

    /** 新品情報ONのときだけ 新品/中古 の選択を出す */
    private fun applyShowNew() {
        if (prefs.showNew) {
            rgCondition.visibility = View.VISIBLE
        } else {
            rgCondition.visibility = View.GONE
            rgCondition.check(R.id.rbUsed)
        }
    }

    // ---------- スキャン → リストに追加 ----------

    private fun scan() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A,
                Barcode.FORMAT_CODE_128) // CODE_128=ブックオフの値札
            .enableAutoZoom()
            .build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { barcode ->
                val raw = barcode.rawValue ?: return@addOnSuccessListener
                if (raw.startsWith("191") || raw.startsWith("192")) {
                    toast("上段（978/979）のバーコードを読んでください")
                    return@addOnSuccessListener
                }
                etCode.setText(raw)
                search(raw)
            }
            .addOnFailureListener { toast("スキャン失敗: ${it.message}") }
    }

    private fun search(input: String, costFromLabel: Boolean = false) {
        val code = input.trim().uppercase(Locale.ROOT)
        BookoffLabel.parse(code)?.let { searchBookoff(it); return }
        if (!Regex("^(\\d{8}|\\d{12,13}|[A-Z0-9]{10})$").matches(code)) {
            toast("JAN（8/13桁）かASIN（10桁）を入力してください")
            return
        }
        if (busy) { toast("前の商品を取得中です"); return }
        busy = true
        val cost = etCost.text.toString().toIntOrNull()
        val used = isUsed()
        progress.visibility = View.VISIBLE
        tvStatus.text = "取得中… $code"
        scraper.fetch(code) { result ->
            busy = false
            progress.visibility = View.INVISIBLE
            result.onSuccess { text ->
                val res = MnParser.parse(text)
                val item = ScanItem(code, res, used, cost, System.currentTimeMillis())
                items.removeAll { it.code == code }
                items.add(0, item)
                ItemStore.save(this, items)
                renderList()
                tvStatus.text = "追加：${res.title.take(30)}（eBay検索中…）"
                etCost.setText("") // 次の商品用に仕入れ値をクリア
                runEbay(item)
                runAmazon(item)
            }.onFailure {
                if (costFromLabel) etCost.setText("") // 次の商品に値札の価格を持ち越さない
                tvStatus.text = "エラー: ${it.message}（$code）"
            }
        }
    }

    /** ブックオフの値札：税込価格を仕入れ値に入れ、商品番号からJANを調べて通常の検索へ */
    private fun searchBookoff(label: BookoffLabel) {
        if (busy) { toast("前の商品を取得中です"); return }
        busy = true
        if (label.price > 0) etCost.setText(label.price.toString())
        progress.visibility = View.VISIBLE
        tvStatus.text = "ブックオフ %,d円 → JANを確認中…".format(label.price)
        bookoff.fetchJan(label.productId) { result ->
            busy = false
            progress.visibility = View.INVISIBLE
            result.onSuccess { jan ->
                etCode.setText(jan)
                search(jan, costFromLabel = true)
            }.onFailure {
                etCost.setText("") // 次の商品に仕入れ値を持ち越さない
                tvStatus.text = "エラー: ${it.message}（${label.productId}）"
            }
        }
    }

    // ---------- リスト表示 ----------

    private fun renderList() {
        listBox.removeAllViews()
        var marked = 0
        for (item in items) {
            val p = ProfitCalc.calc(item, prefs)
            val isMarked = p != null && p.profit >= prefs.markProfit
            if (isMarked) marked++
            listBox.addView(buildRow(item, p, isMarked))
            listBox.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                setBackgroundColor(Color.parseColor("#2C2C2C"))
            })
        }
        tvCount.text = "リスト ${items.size}件　★ ${marked}件"
    }

    private fun buildRow(item: ScanItem, p: Profit?, isMarked: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val mark = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(44))
            gravity = Gravity.CENTER
            textSize = 26f
            if (isMarked) {
                text = "★"
                setTextColor(Color.parseColor("#EF9F27"))
                setOnClickListener { showDetail(item) }
            }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            isClickable = true
            setOnClickListener { showDetail(item) } // タイトル部分のタップで全商品の詳細
        }
        col.addView(TextView(this).apply {
            text = item.res.title.ifBlank { item.code }
            textSize = 14f
            setTextColor(Color.parseColor("#E8E8E8"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val sub = when {
            p != null -> "eBay %,d円 / 仕入 %,d円 / 利益 %,d円".format(p.sell, p.cost, p.profit)
            item.ebayStatus == null -> "eBay検索中…"
            item.ebayStatus == "ok" && item.ebay?.count == 0 -> "eBayに該当なし"
            item.ebayStatus == "ok" -> "国内の仕入れ価格なし（仕入れ値を入れて再検索）"
            else -> "eBay：${item.ebayStatus}"
        }
        col.addView(TextView(this).apply {
            val rank = item.amazon?.rank?.let { "Amazon %,d位 / ".format(it) } ?: ""
            text = "$rank$sub  ${timeFmt.format(Date(item.time))}"
            textSize = 12f
            setTextColor(if (isMarked) Color.parseColor("#FAC775") else Color.parseColor("#878787"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        row.addView(mark)
        row.addView(col)
        return row
    }

    private fun confirmClear() {
        if (items.isEmpty()) { toast("リストは空です"); return }
        AlertDialog.Builder(this)
            .setTitle("リストクリア")
            .setMessage("リストの ${items.size} 件をすべて消します。元に戻せません。")
            .setPositiveButton("消す") { _, _ ->
                items.clear()
                ItemStore.save(this, items)
                englishCache.clear(); imageCache.clear()
                renderList()
                tvStatus.text = "リストをクリアしました"
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    // ---------- 詳細（★をタップ） ----------

    private fun showDetail(item: ScanItem) {
        val res = item.res
        val pad = dp(16)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        fun tv(text: String, size: Float = 13f, color: String = "#D1D1D1", bold: Boolean = false) =
            TextView(this).apply {
                this.text = text
                textSize = size
                setTextColor(Color.parseColor(color))
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, dp(4), 0, 0)
            }

        val iv = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(120), dp(120))
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        box.addView(iv)
        box.addView(tv(res.title, 16f, "#FFFFFF", true))
        val a = item.amazon
        val rank = when {
            a != null && (a.rank != null || a.subRank != null) -> listOfNotNull(
                a.rank?.let { "${a.group} %,d位".format(it) }, a.subRank?.let { "${a.sub} %,d位".format(it) }
            ).joinToString(" / ")
            item.amazonStatus == "ok" -> if (a == null) "Amazonに該当なし" else "ランキングなし"
            item.amazonStatus != null -> item.amazonStatus
            else -> res.rank?.let { "%,d位".format(it) } ?: "未取得（設定でSP-APIのキーを入れると表示）"
        }
        box.addView(tv("JAN ${res.jan ?: "-"} / ASIN ${res.asin ?: a?.asin ?: "-"}\nランキング：$rank", 12f, "#B3B3B3"))

        val p = ProfitCalc.calc(item, prefs)
        if (p != null) {
            val good = p.profit >= prefs.markProfit
            val plus = p.profit > 0
            box.addView(TextView(this).apply {
                text = (if (good) "★ " else "") + "利益 %,d円".format(p.profit)
                textSize = 22f
                setTextColor(Color.parseColor(when { good -> "#C0DD97"; plus -> "#E8E8E8"; else -> "#F7C1C1" }))
                setBackgroundColor(Color.parseColor(when { good -> "#27500A"; plus -> "#2C2C2C"; else -> "#791F1F" }))
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }
            })
            box.addView(tv(("eBay売値 %,d円（$%.2f・出品中の下位25%%）\n− eBay手数料 %,d円 − 送料 %,d円\n− 仕入 %,d円（%s）")
                .format(p.sell, p.sellUsd, p.fees, p.ship, p.cost, p.costSource), 12f, "#B3B3B3"))
        }

        val e = item.ebay
        val rate = prefs.usdJpy
        fun yen(usd: Double?) = usd?.let { "$%.2f（約%,d円）".format(it, (it * rate).toInt()) } ?: "-"
        box.addView(tv(when {
            e == null -> "eBay画像検索：${item.ebayStatus ?: "検索中…"}"
            e.count == 0 -> "eBay画像検索（出品中）：該当なし"
            else -> "eBay画像検索（出品中 ${e.total}件）\n最安 ${yen(e.minUsd)}\n下位25% ${yen(e.p25Usd)}\n中央値 ${yen(e.medianUsd)}\n似ている出品:\n" +
                e.topTitles.joinToString("\n") { "　・" + it.take(60) }
        }, 13f))

        val sb = StringBuilder()
        fun block(label: String, list: List<ShopOffer>) {
            sb.append("■ $label（在庫あり ${list.size}件）\n")
            if (list.isEmpty()) sb.append("  なし\n")
            list.forEach {
                val sellers = it.sellers?.let { n -> "${n}件" } ?: "-"
                sb.append(String.format("  %-10s %7s円  出品%s\n", it.site.take(10), "%,d".format(it.price), sellers))
            }
        }
        block("中古", res.usedOffers)
        if (prefs.showNew) { sb.append("\n"); block("新品", res.newOffers) }
        box.addView(tv(sb.toString().trimEnd(), 12f).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setBackgroundColor(Color.parseColor("#1E1E1E"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        })

        val chips = ChipGroup(this)
        box.addView(chips)
        renderLinks(chips, item)

        val dialog = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("閉じる", null)
            .show()

        loadImage(item, iv) { dialog.isShowing }
        loadEnglish(item) { if (dialog.isShowing) renderLinks(chips, item) }
    }

    private fun renderLinks(chips: ChipGroup, item: ScanItem) {
        chips.removeAllViews()
        val res = item.res
        val code = res.jan ?: item.code
        val kw = enc(res.title.take(40))
        val links = mutableListOf(
            "モノサーチ" to "https://mnsearch.com/item?kwd=${enc(item.code)}",
            "eBay売れた" to "https://www.ebay.com/sch/i.html?_nkw=${enc(code)}&LH_Sold=1&LH_Complete=1",
            "メルカリ売切" to "https://jp.mercari.com/search?keyword=$kw&status=sold_out",
            "ヤフオク落札" to "https://auctions.yahoo.co.jp/closedsearch/closedsearch?p=$kw",
        )
        (res.asin ?: item.amazon?.asin)?.let { links.add(1, "Keepa" to "https://keepa.com/#!product/5-$it") }
        englishCache[item.code]?.let {
            links.add(3, "eBay売れた(英題)" to "https://www.ebay.com/sch/i.html?_nkw=${enc(it)}&LH_Sold=1&LH_Complete=1")
        }
        links.forEach { (label, url) ->
            chips.addView(Chip(this).apply {
                text = label
                setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            })
        }
    }

    private fun loadEnglish(item: ScanItem, onDone: () -> Unit) {
        if (englishCache.containsKey(item.code)) return
        Thread {
            try {
                val (en, by) = Translator.toEbayQuery(item.res.title, item.res.category, prefs.claudeApiKey)
                if (by != "未翻訳") runOnUiThread { englishCache[item.code] = en; onDone() }
            } catch (_: Exception) { }
        }.start()
    }

    private fun loadImage(item: ScanItem, iv: ImageView, alive: () -> Boolean) {
        fun showBytes(b: ByteArray) {
            BitmapFactory.decodeByteArray(b, 0, b.size)?.let { iv.setImageBitmap(it); iv.visibility = View.VISIBLE }
        }
        imageCache[item.code]?.let { showBytes(it); return }
        val url = item.res.imageUrl ?: return
        Thread {
            try {
                val b = URL(url).openStream().use { it.readBytes() }
                imageCache[item.code] = b
                runOnUiThread { if (alive()) showBytes(b) }
            } catch (_: Exception) { }
        }.start()
    }

    /** スキャン直後にeBay画像検索 → 結果をリストに保存して★を判定 */
    private fun runEbay(item: ScanItem) {
        val id = prefs.ebayClientId
        val secret = prefs.ebayClientSecret
        fun finish(ebay: EbaySummary?, status: String) = runOnUiThread {
            val idx = items.indexOfFirst { it.code == item.code && it.time == item.time }
            if (idx < 0) return@runOnUiThread
            val updated = items[idx].copy(ebay = ebay, ebayStatus = status)
            items[idx] = updated
            ItemStore.save(this, items)
            renderList()
            val p = ProfitCalc.calc(updated, prefs)
            val mark = if (p != null && p.profit >= prefs.markProfit) "★ " else ""
            tvStatus.text = "$mark${updated.res.title.take(30)}" +
                (p?.let { "  利益 %,d円".format(it.profit) } ?: "  ${status.takeIf { it != "ok" } ?: "利益計算不可"}")
        }
        if (id.isBlank() || secret.isBlank()) { finish(null, "設定でApp ID/Cert IDを入れてください"); return }
        val imgUrl = item.res.imageUrl
        if (imgUrl == null) { finish(null, "商品画像なし"); return }
        Thread {
            try {
                val image = imageCache[item.code] ?: URL(imgUrl).openStream().use { it.readBytes() }
                    .also { imageCache[item.code] = it }
                val cat = EbayClient.categoryFor(item.res.category)
                var r = EbayClient.searchByImage(id, secret, image, cat)
                if (r.count == 0 && cat != null) r = EbayClient.searchByImage(id, secret, image, null)
                finish(r, "ok")
            } catch (e: Exception) {
                finish(null, "失敗 ${e.message}")
            }
        }.start()
    }

    /** キーが設定済みのときだけ、Amazonランキングを取得してリストに保存 */
    private fun runAmazon(item: ScanItem) {
        val id = prefs.spapiClientId
        val secret = prefs.spapiClientSecret
        val refresh = prefs.spapiRefreshToken
        if (id.isBlank() || secret.isBlank() || refresh.isBlank()) return
        Thread {
            var rank: AmazonRank? = null
            val status = try {
                rank = AmazonClient.fetchRank(id, secret, refresh, item.code, item.res.asin)
                "ok"
            } catch (e: Exception) {
                "失敗 ${e.message}"
            }
            runOnUiThread {
                val idx = items.indexOfFirst { it.code == item.code && it.time == item.time }
                if (idx >= 0) {
                    items[idx] = items[idx].copy(amazon = rank, amazonStatus = status)
                    ItemStore.save(this, items)
                    renderList()
                }
            }
        }.start()
    }

    // ---------- 設定 ----------

    private fun showSettings() {
        val pad = dp(16)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val cbNew = CheckBox(this).apply {
            text = "新品情報を表示"
            isChecked = prefs.showNew
        }
        box.addView(cbNew)
        val edits = Prefs.FIELDS.map { f ->
            box.addView(TextView(this).apply { text = f.label })
            val e = EditText(this).apply {
                setText(prefs.getS(f.key, f.def))
                inputType = when {
                    f.numeric -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                    f.secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    else -> InputType.TYPE_CLASS_TEXT
                }
            }
            box.addView(e)
            f to e
        }
        AlertDialog.Builder(this)
            .setTitle("設定")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("保存") { _, _ ->
                edits.forEach { (f, e) -> prefs.put(f.key, e.text.toString().trim()) }
                prefs.showNew = cbNew.isChecked
                applyShowNew()
                renderList() // 手数料や★の基準が変わったら付け直す
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        scraper.cancel()
        bookoff.cancel()
        super.onDestroy()
    }
}
