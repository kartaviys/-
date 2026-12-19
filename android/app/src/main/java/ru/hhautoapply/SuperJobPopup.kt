package ru.hhautoapply

import android.graphics.Bitmap
import android.os.Message
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/** Временный приёмник ссылки, если кнопка анкеты вызывает window.open, в том числе после загрузки. */
internal class SuperJobPopup(private val parent: WebView, private val origin: String) {
    private val multiple = parent.settings.supportMultipleWindows()
    private val automatic = parent.settings.javaScriptCanOpenWindowsAutomatically
    private var child: WebView? = null
    var destination: String? = null
        private set

    fun start() {
        parent.settings.setSupportMultipleWindows(true)
        parent.settings.javaScriptCanOpenWindowsAutomatically = true
    }

    fun create(view: WebView, result: Message): Boolean {
        if (view !== parent || view.url != origin || child != null) return false
        val transport = result.obj as? WebView.WebViewTransport ?: return false
        val tab = WebView(parent.context)
        child = tab
        tab.settings.apply {
            javaScriptEnabled = false
            allowContentAccess = false
            allowFileAccess = false
            blockNetworkLoads = true
        }
        tab.webViewClient = object : WebViewClient() {
            private fun capture(url: String) {
                if (child === tab && parent.url == origin && destination == null &&
                    EmployerSites.isFormDestination(origin, url)) destination = url
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.isForMainFrame && request.method == "GET") capture(request.url.toString())
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                // Некоторые WebView передают первую навигацию нового окна сразу в onPageStarted.
                capture(url)
                view.stopLoading()
            }
        }
        transport.webView = tab
        result.sendToTarget()
        return true
    }

    fun close() {
        parent.settings.javaScriptCanOpenWindowsAutomatically = automatic
        parent.settings.setSupportMultipleWindows(multiple)
        val tab = child
        child = null
        tab?.stopLoading()
        tab?.destroy()
    }
}
