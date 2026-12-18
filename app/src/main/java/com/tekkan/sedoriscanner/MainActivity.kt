package com.tekkan.sedoriscanner

import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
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
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.net.URL
import java.net.URLEncoder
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
    private lateinit var tvTitle: TextView
    private lateinit var ivProduct: ImageView
    private lateinit var tvMeta: TextView
    private lateinit var tvVerdict: TextView
    private lateinit var tvProfit: TextView
    private lateinit var tvOffers: TextView
    private lateinit var tvEbay: TextView
    private lateinit var linkGroup: ChipGroup

    private var current: MnResult? = null
    private var currentCode: String = ""
    private var forceDetail = false // NG時に判定をタップして一時表示

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        scraper = MnScraper(findViewById<WebView>(R.id.hiddenWebView))

        etCode = findViewById(R.id.etCode)
        etCost = findViewById(R.id.etCost)
        rgCondition = findViewById(R.id.rgCondition)
        rbNew = findViewById(R.id.rbNew)
        swShowNew = findViewById(R.id.swShowNew)
        swShowNew.isChecked = prefs.showNew
        applyShowNew()
        swShowNew.setOnCheckedChangeListener { _, checked ->
            prefs.showNew = checked
            applyShowNew()
            renderResult()
        }
        progress = findViewById(R.id.progress)
        tvStatus = findViewById(R.id.tvStatus)
        tvTitle = findViewById(R.id.tvTitle)
        ivProduct = findViewById(R.id.ivProduct)
        tvMeta = findViewById(R.id.tvMeta)
        tvVerdict = findViewById(R.id.tvVerdict)
        tvProfit = findViewById(R.id.tvProfit)
        tvOffers = findViewById(R.id.tvOffers)
        tvEbay = findViewById(R.id.tvEbay)
        linkGroup = findViewById(R.id.linkGroup)

        findViewById<Button>(R.id.btnScan).setOnClickListener { scan() }
        findViewById<Button>(R.id.btnSearch).setOnClickListener { search(etCode.text.toString()) }
        findViewById<Button>(R.id.btnSettings).setOnClickListener { showSettings() }
        etCode.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { search(etCode.text.toString()); true } else false
        }
        etCost.doAfterTextChanged { forceDetail = false; renderProfit() }
        tvVerdict.setOnClickListener { forceDetail = !forceDetail; renderProfit() }
        rgCondition.setOnCheckedChangeListener { _, _ -> renderResult() }
    }

    // ---------- スキャン ----------

    private fun scan() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A)
            .enableAutoZoom()
            .build()
        GmsBarcodeScanning.getClient(this, options).startScan()
            .addOnSuccessListener { barcode ->
                val raw = barcode.rawValue ?: return@addOnSuccessListener
                // 書籍の2段目バーコード（191/192始まり）は無視
                if (raw.startsWith("191") || raw.startsWith("192")) {
                    toast("上段（978/979）のバーコードを読んでください")
                    return@addOnSuccessListener
                }
                etCode.setText(raw)
                search(raw)
            }
            .addOnFailureListener { toast("スキャン失敗: ${it.message}") }
    }

    // ---------- 検索 ----------

    private fun search(input: String) {
        val code = input.trim().uppercase(Locale.ROOT)
        if (!Regex("^(\\d{8}|\\d{12,13}|[A-Z0-9]{10})$").matches(code)) {
            toast("JAN（8/13桁）かASIN（10桁）を入力してください")
            return
        }
        currentCode = code
        current = null
        forceDetail = false
        englishTitle = null
        clearResult()
        progress.visibility = View.VISIBLE
        tvStatus.text = "モノサーチから取得中… $code"
        scraper.fetch(code) { result ->
            progress.visibility = View.GONE
            result.onSuccess { text ->
                val res = MnParser.parse(text)
                current = res
                tvStatus.text = if (res.complete) "取得完了" else "一部のショップが未取得（タイムアウト）"
                renderResult()
                fetchEbay(res)
            }.onFailure {
                tvStatus.text = "エラー: ${it.message}"
                renderLinks(null)
            }
        }
    }

    private var englishTitle: String? = null

    private fun fetchEbay(res: MnResult) {
        val id = prefs.ebayClientId
        val secret = prefs.ebayClientSecret
        val requested = currentCode
        englishTitle = null

        // 英題は「eBay売れた(英題)」リンク用に裏で作るだけ
        Thread {
            try {
                val (en, by) = Translator.toEbayQuery(res.title, res.category, prefs.claudeApiKey)
                if (by != "未翻訳") runOnUiThread {
                    if (requested == currentCode) { englishTitle = en; current?.let { renderLinks(it) } }
                }
            } catch (_: Exception) { }
        }.start()

        val imgUrl = res.imageUrl
        if (imgUrl == null) {
            ivProduct.visibility = View.GONE
            tvEbay.text = "eBay画像検索：モノサーチに商品画像がありません"
            return
        }
        tvEbay.text = "eBay画像検索：画像を取得中…"
        Thread {
            val image = try {
                URL(imgUrl).openStream().use { it.readBytes() }
            } catch (e: Exception) {
                runOnUiThread { if (requested == currentCode) tvEbay.text = "eBay画像検索：画像の取得に失敗 ${e.message}" }
                return@Thread
            }
            val bmp = BitmapFactory.decodeByteArray(image, 0, image.size)
            runOnUiThread {
                if (requested == currentCode && bmp != null) {
                    ivProduct.setImageBitmap(bmp)
                    ivProduct.visibility = View.VISIBLE
                }
            }
            if (id.isBlank() || secret.isBlank()) {
                runOnUiThread { if (requested == currentCode) tvEbay.text = "eBay画像検索：設定でApp ID/Cert IDを入れてください" }
                return@Thread
            }
            runOnUiThread { if (requested == currentCode) tvEbay.text = "eBay画像検索：検索中…" }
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
                }
            } catch (e: Exception) {
                "eBay画像検索：失敗 ${e.message}"
            }
            runOnUiThread { if (requested == currentCode) tvEbay.text = text }
        }.start()
    }

    // ---------- 表示 ----------

    private fun clearResult() {
        ivProduct.setImageDrawable(null)
        ivProduct.visibility = View.GONE
        tvTitle.text = ""
        tvMeta.text = ""
        tvVerdict.visibility = View.GONE
        tvProfit.text = ""
        tvOffers.text = ""
        tvEbay.text = ""
        linkGroup.removeAllViews()
    }

    private fun isUsed() = !swShowNew.isChecked || rgCondition.checkedRadioButtonId == R.id.rbUsed

    /** 新品OFFなら「新品」ラジオを隠して中古に固定 */
    private fun applyShowNew() {
        if (swShowNew.isChecked) {
            rbNew.visibility = View.VISIBLE
        } else {
            rbNew.visibility = View.GONE
            rgCondition.check(R.id.rbUsed)
        }
    }

    private fun renderResult() {
        val res = current ?: return
        tvTitle.text = res.title
        val rank = res.rank?.let { "%,d位".format(it) } ?: "取得不可（Keepaで確認）"
        tvMeta.text = "JAN ${res.jan ?: "-"} / ASIN ${res.asin ?: "-"}\nランキング：$rank"

        val sb = StringBuilder()
        fun block(label: String, list: List<ShopOffer>) {
            sb.append("■ $label（在庫あり ${list.size}件）\n")
            if (list.isEmpty()) sb.append("  なし\n")
            list.forEach {
                val sellers = it.sellers?.let { n -> "${n}件" } ?: "-"
                sb.append(String.format("  %-10s %7s円  出品%s\n", it.site.take(10), "%,d".format(it.price), sellers))
            }
        }
        when {
            !swShowNew.isChecked -> block("中古", res.usedOffers)
            isUsed() -> { block("中古", res.usedOffers); sb.append("\n"); block("新品", res.newOffers) }
            else -> { block("新品", res.newOffers); sb.append("\n"); block("中古", res.usedOffers) }
        }
        tvOffers.text = sb.toString()

        renderProfit()
        renderLinks(res)
    }

    private fun renderProfit() {
        val res = current ?: return
        val cost = etCost.text.toString().toIntOrNull()
        val p = ProfitCalc.calc(res, isUsed(), cost, prefs)
        val showDetail = p == null || !p.hasCost || p.ok || forceDetail
        tvOffers.visibility = if (showDetail) View.VISIBLE else View.GONE
        if (p == null) {
            tvVerdict.visibility = View.VISIBLE
            tvVerdict.text = "価格データなし"
            tvVerdict.setBackgroundColor(Color.parseColor("#444444"))
            tvProfit.text = ""
            return
        }
        tvVerdict.visibility = View.VISIBLE
        when {
            !p.hasCost -> {
                tvVerdict.text = "仕入れ上限 %,d円".format(p.sell - p.fees - prefs.minProfit)
                tvVerdict.setBackgroundColor(Color.parseColor("#2C2C2C"))
            }
            p.ok -> {
                tvVerdict.text = "OK  利益 %,d円".format(p.profit)
                tvVerdict.setBackgroundColor(Color.parseColor("#27500A"))
            }
            else -> {
                tvVerdict.text = "NG  利益 %,d円".format(p.profit) +
                    if (forceDetail) "\n（タップで詳細を隠す）" else "\n（タップで詳細）"
                tvVerdict.setBackgroundColor(Color.parseColor("#791F1F"))
            }
        }
        val roi = p.roi?.let { "  ROI %.0f%%".format(it) } ?: ""
        tvProfit.text = "売値 %,d円（%s） − 手数料等 %,d円%s".format(p.sell, p.source, p.fees, roi)
    }

    private fun renderLinks(res: MnResult?) {
        linkGroup.removeAllViews()
        val code = res?.jan ?: currentCode
        val kw = enc((res?.title ?: code).take(40))
        val links = mutableListOf(
            "モノサーチ" to "https://mnsearch.com/item?kwd=${enc(currentCode)}",
            "eBay売れた" to "https://www.ebay.com/sch/i.html?_nkw=${enc(code)}&LH_Sold=1&LH_Complete=1",
            "メルカリ売切" to "https://jp.mercari.com/search?keyword=$kw&status=sold_out",
            "ヤフオク落札" to "https://auctions.yahoo.co.jp/closedsearch/closedsearch?p=$kw",
        )
        res?.asin?.let { links.add(1, "Keepa" to "https://keepa.com/#!product/5-$it") }
        englishTitle?.let {
            links.add(3, "eBay売れた(英題)" to "https://www.ebay.com/sch/i.html?_nkw=${enc(it)}&LH_Sold=1&LH_Complete=1")
        }
        links.forEach { (label, url) ->
            linkGroup.addView(Chip(this).apply {
                text = label
                setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            })
        }
    }

    // ---------- 設定 ----------

    private fun showSettings() {
        val pad = (16 * resources.displayMetrics.density).toInt()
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
                renderProfit()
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
