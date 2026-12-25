package com.tekkan.sedoriscanner

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView

/**
 * ブックオフの値札（CODE128・17〜18桁）
 * 1〜10桁=商品番号 / 11〜17桁=税込価格 / 18桁目は意味不明なので無視
 */
data class BookoffLabel(val productId: String, val price: Int) {
    companion object {
        private val FORMAT = Regex("^(\\d{10})(\\d{7})\\d?$")
        private val JAN = Regex("JAN[^0-9A-Za-z]{0,20}(\\d{13}|\\d{8})(?!\\d)")

        fun parse(raw: String): BookoffLabel? {
            val m = FORMAT.find(raw.trim()) ?: return null
            return BookoffLabel(m.groupValues[1], m.groupValues[2].toInt())
        }

        fun findJan(pageText: String): String? = JAN.find(pageText)?.groupValues?.get(1)
    }
}

/** 商品番号 → ブックオフオンラインの商品ページ → JAN（1スキャン=1ページ表示） */
class BookoffLookup(private val webView: WebView) {
    private val handler = Handler(Looper.getMainLooper())
    private var requestId = 0

    fun fetchJan(productId: String, cb: (Result<String>) -> Unit) {
        val id = ++requestId
        val started = SystemClock.elapsedRealtime()
        webView.stopLoading()
        webView.loadUrl("https://shopping.bookoff.co.jp/used/$productId")
        // 前のページを読まないよう、URLに商品番号が入っていることも確かめる
        val js = "(location.href.indexOf('$productId')>=0&&document.body)?document.body.textContent:''"
        fun poll() {
            if (id != requestId) return
            webView.evaluateJavascript(js) { raw ->
                if (id != requestId) return@evaluateJavascript
                val text = MnScraper.decode(raw)
                val jan = BookoffLabel.findJan(text)
                when {
                    jan != null -> { requestId++; webView.stopLoading(); cb(Result.success(jan)) }
                    SystemClock.elapsedRealtime() - started > TIMEOUT_MS -> {
                        requestId++
                        webView.stopLoading()
                        cb(Result.failure(Exception("ブックオフのページからJANを取得できません")))
                    }
                    else -> handler.postDelayed({ poll() }, 400)
                }
            }
        }
        handler.postDelayed({ poll() }, 500)
    }

    fun cancel() { requestId++; handler.removeCallbacksAndMessages(null) }

    private companion object { const val TIMEOUT_MS = 12_000L }
}
