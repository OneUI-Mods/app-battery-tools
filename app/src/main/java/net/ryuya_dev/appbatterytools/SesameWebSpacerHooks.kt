package net.ryuya_dev.appbatterytools

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.webkit.WebView
import android.webkit.WebViewClient
import java.util.Collections
import java.util.WeakHashMap
import net.ryuya_dev.appbatterytools.SesameWebSpacerPolicy as Policy

/** セサミの WebView に限り、読み込み完了とモジュールの再読み込み時に余白を補正する。 */
internal class SesameWebSpacerHooks(
    private val module: BatteryHookSession,
    private val context: Application,
) {
    private val main = Handler(Looper.getMainLooper())
    private val hookedClients = Collections.synchronizedSet(mutableSetOf<Class<*>>())
    private val trackedWebViews = Collections.synchronizedMap(WeakHashMap<WebView, Boolean>())
    @Volatile private var retired = false

    fun install() {
        check(context.packageName == Targets.SESAME)
        module.onRetire {
            retired = true
            main.removeCallbacksAndMessages(null)
            if (Looper.myLooper() == main.looper) cleanup() else main.post(::cleanup)
        }

        val setClient =
            WebView::class.java.getDeclaredMethod("setWebViewClient", WebViewClient::class.java)
        module.hook(setClient).interceptUntilRetirement { chain ->
            (chain.args[0] as? WebViewClient)?.let(::hookClient)
            chain.proceed()
        }
        val loadUrl = WebView::class.java.getDeclaredMethod("loadUrl", String::class.java)
        module.hook(loadUrl).interceptUntilRetirement { chain ->
            val result = chain.proceed()
            (chain.thisObject as? WebView)?.let { applyIfEligible(it, requireLoaded = true) }
            result
        }

        // 再読み込み前から表示中のページには、完了通知が再び届くとは限らない。
        main.post {
            if (retired) return@post
            runCatching { WindowInspector.getGlobalWindowViews() }
                .getOrNull()
                .orEmpty()
                .forEach(::visit)
        }
    }

    private fun visit(view: View) {
        if (view is WebView) {
            runCatching { view.webViewClient }.getOrNull()?.let(::hookClient)
            applyIfEligible(view)
        } else if (view is ViewGroup) {
            for (index in 0 until view.childCount) view.getChildAt(index)?.let(::visit)
        }
    }

    private fun hookClient(client: WebViewClient) {
        val type = client.javaClass
        if (retired || !hookedClients.add(type)) return
        runCatching {
            val onPageFinished =
                type.getMethod("onPageFinished", WebView::class.java, String::class.java)
            // 異なる派生クラスが同じ実装を継承していても、登録は一度に限る。
            val owner = onPageFinished.declaringClass
            if (owner != type && !hookedClients.add(owner)) return
            module.hook(onPageFinished).interceptUntilRetirement { chain ->
                val result = chain.proceed()
                (chain.args[0] as? WebView)?.let { applyIfEligible(it) }
                result
            }
        }
            .onFailure { Log.w("AppBatteryTools", "セサミのページ読み込み完了を監視できませんでした", it) }
    }

    private fun applyIfEligible(webView: WebView, requireLoaded: Boolean = false) {
        if (retired) return
        trackedWebViews[webView] = true
        // 読み込み途中なら onPageFinished に任せ、遷移前の URL や引数は信用しない。
        if (requireLoaded && runCatching { webView.progress }.getOrNull() != 100) return
        evaluate(webView, Policy.installScript)
    }

    private fun cleanup() {
        val views = synchronized(trackedWebViews) { trackedWebViews.keys.toList() }
        trackedWebViews.clear()
        for (view in views) evaluate(view, Policy.cleanupScript)
    }

    private fun evaluate(webView: WebView, script: String) {
        // 既に破棄されたビューがあっても他のページの処理を続ける。
        runCatching {
            if (Policy.isSesameWebOrigin(webView.url)) webView.evaluateJavascript(script, null)
        }
            .onFailure { Log.w("AppBatteryTools", "セサミの余白補正を切り替えられませんでした", it) }
    }
}
