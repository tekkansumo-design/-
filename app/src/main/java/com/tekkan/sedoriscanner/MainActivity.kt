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
import com.google.android.material.switchmaterial.SwitchMaterial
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

    private lateinit var etCode: EditText
    private lateinit var etCost: EditText
    private lateinit var rgCondition: RadioGroup
    private lateinit var rbNew: RadioButton
    private lateinit var swShowNew: SwitchMaterial
    private lateinit var progress: ProgressBar
    private lateinit var tvStatus: TextView
    private lateinit var tvCount: TextView
    private lateinit var listBox: LinearLayout

    private lateinit var items: MutableList<ScanItem>
    private var busy = false

    // 詳細を開いたときの取得結果（同じ商品を開き直してもAPIを再度呼ばない）
    private val ebayCache = HashMap<String, String>()
    private val englishCache = HashMap<String, String>()
    private val imageCache = HashMap<String, ByteArray>()

    private val timeFmt = SimpleDateFormat("M/d HH:mm", Locale.JAPAN)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        scraper = MnScraper(findViewById<WebView>(R.id.hiddenWebView))
        items = ItemStore.load(this)

        etCode = findViewById(R.id.etCode)
        etCost = findViewById(R.id.etCost)
        rgCondition = findViewById(R.id.rgCondition)
        rbNew = findViewById(R.id.rbNew)
        swShowNew = findViewById(R.id.swShowNew)
        progress = findViewById(R.id.progress)
        tvStatus = findViewById(R.id.tvStatus)
        tvCount = findViewById(R.id.tvCount)
        listBox = findViewById(R.id.listBox)

        swShowNew.isChecked = prefs.showNew
        applyShowNew()
        swShowNew.setOnCheckedChangeListener { _, checked ->
            prefs.showNew = checked
            applyShowNew()
        }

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

    private fun isUsed() = !swShowNew.isChecked || rgCondition.checkedRadioButtonId == R.id.rbUsed

    private fun applyShowNew() {
        if (swShowNew.isChecked) {
            rbNew.visibility = View.VISIBLE
        } else {
            rbNew.visibility = View.GONE
            rgCondition.check(R.id.rbUsed)
        }
    }

    // ---------- スキャン → リストに追加 ----------

    private fun scan() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A)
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

    private fun search(input: String) {
        val code = input.trim().uppercase(Locale.ROOT)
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
            progress.visibility = View.GONE
            result.onSuccess { text ->
                val res = MnParser.parse(text)
                val item = ScanItem(code, res, used, cost, System.currentTimeMillis())
                items.removeAll { it.code == code }
                items.add(0, item)
                ItemStore.save(this, items)
                renderList()
                val p = ProfitCalc.calc(res, used, cost, prefs)
                val mark = if (p != null && p.profit >= prefs.markProfit) "★ " else ""
                tvStatus.text = "${mark}追加：${res.title.take(30)}" +
                    (p?.let { "  利益 %,d円".format(it.profit) } ?: "  価格データなし")
                etCost.setText("") // 次の商品用に仕入れ値をクリア
            }.onFailure {
                tvStatus.text = "エラー: ${it.message}（$code）"
            }
        }
    }

    // ---------- リスト表示 ----------

    private fun renderList() {
        listBox.removeAllViews()
        var marked = 0
        for (item in items) {
            val p = ProfitCalc.calc(item.res, item.used, item.cost, prefs)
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
        val cond = if (item.used) "中古" else "新品"
        val profitText = p?.let { "売値 %,d円 / 利益 %,d円".format(it.sell, it.profit) } ?: "価格データなし"
        val costText = item.cost?.let { " / 仕入 %,d円".format(it) } ?: ""
        col.addView(TextView(this).apply {
            text = "$cond  $profitText$costText  ${timeFmt.format(Date(item.time))}"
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
                ebayCache.clear(); englishCache.clear(); imageCache.clear()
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
        val rank = res.rank?.let { "%,d位".format(it) } ?: "取得不可（Keepaで確認）"
        box.addView(tv("JAN ${res.jan ?: "-"} / ASIN ${res.asin ?: "-"}\nランキング：$rank", 12f, "#B3B3B3"))

        ProfitCalc.calc(res, item.used, item.cost, prefs)?.let { p ->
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
            val roi = p.roi?.let { "  ROI %.0f%%".format(it) } ?: ""
            val cost = item.cost?.let { "%,d円".format(it) } ?: "未入力（0円で計算）"
            box.addView(tv("売値 %,d円（%s） − 手数料等 %,d円 − 仕入 %s%s".format(p.sell, p.source, p.fees, cost, roi), 12f, "#B3B3B3"))
        }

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
        if (swShowNew.isChecked) { sb.append("\n"); block("新品", res.newOffers) }
        box.addView(tv(sb.toString().trimEnd(), 12f).apply {
            typeface = android.graphics.Typeface.MONOSPACE
            setBackgroundColor(Color.parseColor("#1E1E1E"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        })

        val tvEbay = tv("eBay画像検索：準備中…", 13f)
        box.addView(tvEbay)
        val chips = ChipGroup(this)
        box.addView(chips)
        renderLinks(chips, item)

        val dialog = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("閉じる", null)
            .show()

        loadEbay(item, tvEbay, iv) { dialog.isShowing }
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
        res.asin?.let { links.add(1, "Keepa" to "https://keepa.com/#!product/5-$it") }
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

    private fun loadEbay(item: ScanItem, tvEbay: TextView, iv: ImageView, alive: () -> Boolean) {
        val res = item.res
        fun show(text: String) = runOnUiThread { if (alive()) tvEbay.text = text }
        imageCache[item.code]?.let { bytes ->
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { iv.setImageBitmap(it); iv.visibility = View.VISIBLE }
        }
        ebayCache[item.code]?.let { tvEbay.text = it; return }

        val imgUrl = res.imageUrl
        if (imgUrl == null) { tvEbay.text = "eBay画像検索：商品画像がありません"; return }
        val id = prefs.ebayClientId
        val secret = prefs.ebayClientSecret
        Thread {
            val image = imageCache[item.code] ?: try {
                URL(imgUrl).openStream().use { it.readBytes() }.also { imageCache[item.code] = it }
            } catch (e: Exception) {
                show("eBay画像検索：画像の取得に失敗 ${e.message}")
                return@Thread
            }
            BitmapFactory.decodeByteArray(image, 0, image.size)?.let { bmp ->
                runOnUiThread { if (alive()) { iv.setImageBitmap(bmp); iv.visibility = View.VISIBLE } }
            }
            if (id.isBlank() || secret.isBlank()) {
                show("eBay画像検索：設定でApp ID/Cert IDを入れてください")
                return@Thread
            }
            show("eBay画像検索：検索中…")
            val text = try {
                val cat = EbayClient.categoryFor(res.category)
                var s = EbayClient.searchByImage(id, secret, image, cat)
                if (s.count == 0 && cat != null) s = EbayClient.searchByImage(id, secret, image, null)
                if (s.count == 0) "eBay画像検索（出品中）：該当なし"
                else {
                    val rate = prefs.usdJpy
                    fun yen(usd: Double?) = usd?.let { "$%.2f（約%,d円）".format(it, (it * rate).toInt()) } ?: "-"
                    val tops = s.topTitles.joinToString("\n") { "　・" + it.take(60) }
                    "eBay画像検索（出品中 ${s.total}件）\n最安 ${yen(s.minUsd)}\n中央値 ${yen(s.medianUsd)}\n似ている出品:\n$tops"
                        .also { ebayCache[item.code] = it }
                }
            } catch (e: Exception) {
                "eBay画像検索：失敗 ${e.message}"
            }
            show(text)
        }.start()
    }

    // ---------- 設定 ----------

    private fun showSettings() {
        val pad = dp(16)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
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
                renderList() // 手数料や★の基準が変わったら付け直す
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        scraper.cancel()
        super.onDestroy()
    }
}
