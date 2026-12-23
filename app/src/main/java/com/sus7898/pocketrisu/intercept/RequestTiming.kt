package com.sus7898.pocketrisu.intercept

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Turns the page's Resource Timing entries (ui/TimingBridge) into log lines. [RequestObserver] only
 * sees a request start; this shows how long it took and where the time went:
 *   slow chat-content chaId=ab12cd34 idx=0 status=200 total=8123ms queue=12ms conn=0ms first=8001ms size=40KB start=17:10:03.120
 *   60s n=412 slow=3 busy=2/4800ms | asset-manifests n=380 cached=12 avg=210ms max=8123ms 21.3MB | …
 * queue = waiting inside the WebView (connection limit), conn = opening a new connection, first =
 * until the first response byte. busy = page scripts blocking the page: count/longest.
 * Slow requests get a line each (capped per route), the rest only the summary, so thousands of asset requests
 * cannot push everything else out of the rotating files. Names, queries and bodies never get here.
 */
class RequestTiming(private val log: (String) -> Unit) {
    data class Entry(
        val path: String,
        val startEpochMs: Long,
        val queueMs: Long,
        val connectMs: Long,
        val firstByteMs: Long,
        val totalMs: Long,
        val bytes: Long,
        val status: Int,
    )

    private class Stat {
        var n = 0
        var cached = 0
        var totalMs = 0L
        var maxMs = 0L
        var bytes = 0L
    }

    private val stats = HashMap<String, Stat>()
    private var windowStart = 0L
    private var slowCount = 0
    private val slowLines = HashMap<String, Int>()
    private var busyCount = 0
    private var busyMaxMs = 0L

    val isEmpty get() = stats.isEmpty() && busyCount == 0

    /** One batch from the page: a line per request, tab separated in [Entry] order, or "busy start duration". */
    fun onBatch(message: String, now: Long) {
        for (line in message.take(MAX_MESSAGE_CHARS).lineSequence()) {
            if (line.startsWith("busy\t")) addBusy(line.split('\t'), now) else parse(line)?.let { add(it, now) }
        }
    }

    private fun addBusy(f: List<String>, now: Long) {
        val start = f.getOrNull(1)?.toLongOrNull() ?: return
        val ms = f.getOrNull(2)?.toLongOrNull() ?: return
        if (isEmpty) windowStart = now
        busyCount++
        busyMaxMs = maxOf(busyMaxMs, ms)
        if (ms >= SLOW_MS) logSlow("page-busy") { "slow page-busy total=${ms}ms start=${time(start)}" }
    }

    fun add(e: Entry, now: Long) {
        if (isEmpty) windowStart = now
        val stat = stats.getOrPut(route(e.path)) { Stat() }
        stat.n++
        stat.totalMs += e.totalMs
        stat.maxMs = maxOf(stat.maxMs, e.totalMs)
        stat.bytes += e.bytes
        if (e.bytes == 0L && e.status == 200) stat.cached++ // served by the WebView's own cache
        if (e.totalMs < SLOW_MS) return
        logSlow(route(e.path)) {
            // A request that never got a response (timeout, abort) reports status 0 and none of the steps.
            val steps = if (e.firstByteMs >= 0) "queue=${e.queueMs}ms conn=${e.connectMs}ms first=${e.firstByteMs}ms" else "first=none"
            "slow ${label(e.path)} status=${e.status} total=${e.totalMs}ms $steps size=${size(e.bytes)} start=${time(e.startEpochMs)}"
        }
    }

    /** Capped per route: a flood of one kind must not hide the one line that explains a stall. */
    private fun logSlow(route: String, line: () -> String) {
        slowCount++
        val n = (slowLines[route] ?: 0) + 1
        slowLines[route] = n
        if (n <= MAX_SLOW_LINES) log(line())
    }

    fun flush(now: Long) {
        if (isEmpty) return
        val byTime = stats.entries.sortedByDescending { it.value.totalMs }
        val shown = byTime.take(MAX_ROUTES).joinToString(" | ") { (route, s) ->
            val cached = if (s.cached > 0) " cached=${s.cached}" else ""
            "$route n=${s.n}$cached avg=${s.totalMs / s.n}ms max=${s.maxMs}ms ${size(s.bytes)}"
        }
        val more = if (byTime.size > MAX_ROUTES) " | +${byTime.size - MAX_ROUTES} routes" else ""
        val busy = if (busyCount > 0) " busy=$busyCount/${busyMaxMs}ms" else ""
        log("${(now - windowStart) / 1000}s n=${stats.values.sumOf { it.n }} slow=$slowCount$busy | $shown$more")
        stats.clear()
        slowCount = 0
        slowLines.clear()
        busyCount = 0
        busyMaxMs = 0
    }

    companion object {
        const val SLOW_MS = 3_000L
        private const val MAX_SLOW_LINES = 5
        private const val MAX_ROUTES = 8
        private const val MAX_MESSAGE_CHARS = 512 * 1024

        private val word = Regex("[a-z0-9_-]{1,32}")

        /** Path parts that are fixed route words. Anything else is an id or a file name: "*". */
        private val routeWords = setOf(
            "activate", "all", "archive", "archived", "bulk-read", "bulk-write", "claim", "download", "export",
            "flush", "import", "index", "inline", "list", "optimize", "owner", "refresh", "resolve", "restore",
            "save", "server", "snapshots", "stats", "status", "stream", "usage", "wal-checkpoint",
        )

        fun parse(line: String): Entry? {
            val f = line.split('\t')
            if (f.size != 8 || !f[0].startsWith("/")) return null
            val n = f.drop(1).map { it.toLongOrNull() ?: return null }
            return Entry(f[0], n[0], n[1], n[2], n[3], n[4].coerceAtLeast(0), n[5].coerceAtLeast(0), n[6].toInt())
        }

        /** Aggregation key: "/api/chat-content/<id>/0" → "chat-content", assets keep their kind. */
        fun route(path: String): String {
            val parts = parts(path)
            if (parts[0] == "asset") return "asset " + (RequestObserver.decodeHexKey(parts.getOrNull(1))?.substringBefore('/', "?") ?: "?")
                .takeIf { word.matches(it) }.orEmpty().ifEmpty { "?" }
            val tail = parts.drop(1).filter { it in routeWords }
            return (listOf(if (word.matches(parts[0])) parts[0] else "?") + tail).joinToString("/")
        }

        /** For slow lines: the route plus the shortened id, enough to match [RequestObserver]'s lines. */
        fun label(path: String): String {
            val parts = parts(path)
            return when (parts[0]) {
                "asset" -> "asset " + RequestObserver.shortKey(RequestObserver.decodeHexKey(parts.getOrNull(1)))
                "chat-content" -> "chat-content chaId=${parts.getOrNull(1)?.take(8)} idx=${parts.getOrNull(2)?.take(6)}"
                "model-jobs" -> "${route(path)} ${parts.getOrNull(1)?.take(8).orEmpty()}".trim()
                else -> route(path)
            }
        }

        private fun parts(path: String) = path.removePrefix("/").removePrefix("api/").split('/')

        private fun time(epochMs: Long) = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date(epochMs))

        private fun size(bytes: Long) = when {
            bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1fMB", bytes / 1048576.0)
            else -> "${(bytes + 1023) / 1024}KB"
        }
    }
}
