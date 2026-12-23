package com.sus7898.pocketrisu.ui

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.sus7898.pocketrisu.intercept.RequestTiming
import com.sus7898.pocketrisu.log.AppLog

/**
 * shouldInterceptRequest never learns when a request finished, so the page reports its own Resource
 * Timing entries for the server routes (docs/LOGGING.md §6). Only the path and numbers cross the port — the query
 * string is dropped in the page — and [RequestTiming] shortens the path before it is logged.
 * Long tasks (page scripts blocking the page) are reported too: no request shows that time.
 * All calls arrive on the main thread.
 */
object TimingBridge {
    private const val TAG = "Timing"
    private const val PORT_NAME = "PocketRisuAppTiming"
    private const val WINDOW_MS = 60_000L

    private val timing = RequestTiming { AppLog.i(TAG, it) }
    private val handler = Handler(Looper.getMainLooper())
    private val flushTask = Runnable { flush() }

    fun install(webView: WebView, origin: String) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            AppLog.w(TAG, "WebView lacks WEB_MESSAGE_LISTENER/DOCUMENT_START_SCRIPT; no response times")
            return
        }
        WebViewCompat.addWebMessageListener(webView, PORT_NAME, setOf(origin)) { _, message, _, isMainFrame, _ ->
            if (!isMainFrame) return@addWebMessageListener
            val wasEmpty = timing.isEmpty
            timing.onBatch(message.data ?: return@addWebMessageListener, System.currentTimeMillis())
            if (wasEmpty && !timing.isEmpty) handler.postDelayed(flushTask, WINDOW_MS)
        }
        WebViewCompat.addDocumentStartJavaScript(webView, SCRIPT, setOf(origin))
    }

    /** Writes the running summary now; called when the activity pauses. */
    fun flush() {
        handler.removeCallbacks(flushTask)
        timing.flush(System.currentTimeMillis())
    }

    private val SCRIPT = """
        (function(){
          try {
            var port = window.$PORT_NAME;
            if (!port || window.top !== window || !window.PerformanceObserver) return;
            var lines = [], timer = 0;
            var send = function(){ timer = 0; var m = lines.join('\n'); lines = []; port.postMessage(m); };
            var queue = function(){ if (lines.length && !timer) timer = setTimeout(send, 500); };
            new PerformanceObserver(function(list){
              list.getEntries().forEach(function(e){
                var u = new URL(e.name);
                if (u.origin !== location.origin || !/^\/(api|proxy|proxy2|proxy-stream-jobs|hub-proxy)(\/|$)/.test(u.pathname)) return;
                // On a reused connection connectStart equals fetchStart and the wait only shows up before
                // requestStart, so take the wait as whatever opening a connection does not explain.
                var conn = e.requestStart ? e.connectEnd - e.domainLookupStart : 0;
                lines.push([
                  u.pathname,
                  Math.round(performance.timeOrigin + e.startTime),
                  e.requestStart ? Math.round(e.requestStart - e.startTime - conn) : 0,
                  Math.round(conn),
                  e.responseStart ? Math.round(e.responseStart - e.startTime) : -1,
                  Math.round(e.duration),
                  e.transferSize || 0,
                  e.responseStatus || 0
                ].join('\t'));
              });
              queue();
            }).observe({ type: 'resource', buffered: true });
            new PerformanceObserver(function(list){
              list.getEntries().forEach(function(e){
                if (e.duration >= 200) lines.push(['busy', Math.round(performance.timeOrigin + e.startTime), Math.round(e.duration)].join('\t'));
              });
              queue();
            }).observe({ type: 'longtask', buffered: true });
          } catch (e) { console.warn('[PocketRisuApp] timing bridge install failed', e); }
        })();
    """.trimIndent()
}
