package com.tekkan.sedoriscanner

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONArray
import java.net.URLEncoder

/**
 * モノサーチの商品ページを見えないWebViewで開き、
 * 全ショップの価格取得が終わったらページのテキストを返す。
 * 1スキャン=1ページ表示なので、ブラウザで普通に見るのと同じ負荷。
 */
@SuppressLint("SetJavaScriptEnabled")
class MnScraper(private val webView: WebView) {

    private val handler = Handler(Looper.getMainLooper())
    private var callback: ((Result<String>) -> Unit)? = null
    private var startedAt = 0L
    private var requestId = 0

    private val pollRunnable = Runnable { poll() }

    init {
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.blockNetworkImage = true // 画像は不要なので読み込まない
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                schedulePoll(300)
            }
        }
    }

    fun fetch(code: String, cb: (Result<String>) -> Unit) {
        cancel()
        requestId++
        callback = cb
        startedAt = SystemClock.elapsedRealtime()
        val url = "https://mnsearch.com/item?kwd=" + URLEncoder.encode(code, "UTF-8")
        webView.loadUrl(url)
        schedulePoll(1500)
    }

    fun cancel() {
        handler.removeCallbacks(pollRunnable)
        callback = null
        webView.stopLoading()
    }

    private fun schedulePoll(delayMs: Long) {
        handler.removeCallbacks(pollRunnable)
        handler.postDelayed(pollRunnable, delayMs)
    }

    private fun finish(result: Result<String>) {
        handler.removeCallbacks(pollRunnable)
        val cb = callback ?: return
        callback = null
        cb(result)
    }

    private fun poll() {
        if (callback == null) return
        val myId = requestId
        val js = "(function(){" +
            "var img='';var ims=document.images;" +
            "for(var i=0;i<ims.length;i++){var s=ims[i].getAttribute('data-src')||ims[i].getAttribute('src')||'';" +
            "if(/media-amazon|images-amazon|ssl-images-amazon/.test(s)){img=s;break;}}" +
            "return document.title + '\\n" + MnParser.TITLE_MARK + "\\n' + " +
            "(document.body ? document.body.innerText : '') + '\\n" + MnParser.IMG_MARK + "' + img;})()"
        webView.evaluateJavascript(js) { raw ->
            if (myId != requestId || callback == null) return@evaluateJavascript
            val text = decode(raw)
            val elapsed = SystemClock.elapsedRealtime() - startedAt
            val m = PROGRESS.find(text)
            when {
                text.contains("商品検索エラー") ->
                    finish(Result.failure(Exception("モノサーチで商品が見つかりません")))
                m != null && m.groupValues[1] == m.groupValues[2] && m.groupValues[2] != "0" ->
                    finish(Result.success(text))
                elapsed > TIMEOUT_MS -> {
                    if (text.contains("在庫あり")) finish(Result.success(text)) // 途中まででも返す
                    else finish(Result.failure(Exception("タイムアウト（モノサーチの応答なし）")))
                }
                else -> schedulePoll(600)
            }
        }
    }

    companion object {
        fun decode(raw: String?): String {
            if (raw == null || raw == "null") return ""
            return try {
                JSONArray("[$raw]").getString(0)
            } catch (e: Exception) {
                raw
            }
        }

        private const val TIMEOUT_MS = 20_000L
        private val PROGRESS = Regex("価格の取得\\s*(\\d+)\\s*/\\s*(\\d+)")
    }
}
