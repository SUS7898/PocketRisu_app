package com.sus7898.pocketrisu.intercept

import com.sus7898.pocketrisu.log.Redactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestTimingTest {
    private val lines = mutableListOf<String>()
    private val timing = RequestTiming { lines += it }

    private fun hex(s: String) = s.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
    private fun line(path: String, total: Long, first: Long = total, status: Int = 200, bytes: Long = 2048) =
        "$path\t1766477403120\t5\t2\t$first\t$total\t$bytes\t$status"

    @Test
    fun `slow requests get a line, fast ones only the summary`() {
        timing.onBatch(line("/api/chat-content/0123456789abcdef/2", 8123, first = 8001) + "\n" + line("/api/read", 40), 1_000)
        assertEquals(1, lines.size)
        assertTrue(lines[0], lines[0].startsWith("slow chat-content chaId=01234567 idx=2 status=200 total=8123ms queue=5ms conn=2ms first=8001ms size=2KB start="))
        timing.flush(61_000)
        assertEquals("60s n=2 slow=1 | chat-content n=1 avg=8123ms max=8123ms 2KB | read n=1 avg=40ms max=40ms 2KB", lines[1])
        timing.flush(62_000)
        assertEquals("nothing new, nothing logged", 2, lines.size)
    }

    @Test
    fun `page stalls and cache hits show up in the summary`() {
        timing.onBatch("busy\t1766477403120\t4800\nbusy\t1766477403120\t250\nbusy\tx", 0)
        assertEquals(1, lines.size)
        assertTrue(lines[0], lines[0].startsWith("slow page-busy total=4800ms start="))
        timing.onBatch(line("/api/asset-manifests/id", 3, bytes = 0) + "\n" + line("/api/asset-manifests/id", 9, status = 0, bytes = 0), 0)
        timing.flush(60_000)
        assertEquals("60s n=2 slow=1 busy=2/4800ms | asset-manifests n=2 cached=1 avg=6ms max=9ms 0KB", lines[1])
        assertTrue(timing.isEmpty)
    }

    @Test
    fun `a flood of slow requests is capped but counted`() {
        repeat(1_097) { timing.onBatch(line("/api/asset-manifests/id$it", 30_000, first = -1, status = 0), 0) }
        assertEquals(5, lines.size)
        assertTrue(lines[0], lines[0].contains("status=0") && lines[0].contains("first=none"))
        timing.onBatch(line("/api/chat-content/0123456789abcdef/2", 95_000), 0)
        assertTrue("another route still gets its line", lines.last().startsWith("slow chat-content "))
        timing.flush(60_000)
        assertTrue(lines.last(), lines.last().startsWith("60s n=1098 slow=1098 | asset-manifests n=1097 "))
    }

    @Test
    fun `ids and file names never become route names`() {
        assertEquals("asset inlay", RequestTiming.route("/api/asset/" + hex("inlay/0123456789abcdef")))
        assertEquals("asset ?", RequestTiming.route("/api/asset/zz"))
        assertEquals("asset ?", RequestTiming.route("/api/asset/" + hex("이름/사진")))
        assertEquals("backup/server/download", RequestTiming.route("/api/backup/server/download/%EC%9D%B4%EB%A6%84.bin"))
        assertEquals("model-jobs/stream 10458082", RequestTiming.label("/api/model-jobs/10458082-1447-45e6/stream"))
        assertEquals("characters/archive", RequestTiming.label("/api/characters/secret-id/archive"))
        assertEquals("proxy2", RequestTiming.route("/proxy2"))
        assertEquals("hub-proxy", RequestTiming.route("/hub-proxy/some/name"))
        assertEquals("?", RequestTiming.route("/api/%EC%9D%B4%EB%A6%84"))
    }

    @Test
    fun `malformed lines are dropped and output survives the redactor`() {
        assertNull(RequestTiming.parse(""))
        assertNull(RequestTiming.parse("/api/read\t1\t2\t3\t4\t5\t6"))
        assertNull(RequestTiming.parse("api/read\t1\t2\t3\t4\t5\t6\t7"))
        assertNull(RequestTiming.parse("/api/read\tx\t2\t3\t4\t5\t6\t7"))
        timing.onBatch(line("/api/token/refresh", 5_000), 0)
        timing.flush(1_000)
        lines.forEach { assertEquals(it, Redactor.redact(it)) }
        assertFalse(lines.isEmpty())
    }
}
