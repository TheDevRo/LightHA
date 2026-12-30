package home.kiosk

import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * Throwaway check for the stale screensaver page: a server like ImmichFrame (Last-Modified + ETag,
 * no Cache-Control) whose page imports a hashed script that an "update" deletes.
 */
@RunWith(AndroidJUnit4::class)
class SaverCacheTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private lateinit var server: ServerSocket
    @Volatile private var hash = "aaa"
    @Volatile private var failPages = 0
    private val pageHits = AtomicInteger()
    private val url get() = "http://127.0.0.1:${server.localPort}/"

    @Before fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) { while (!server.isClosed) try { serve(server.accept()) } catch (_: Exception) {} }
        ins.runOnMainSync { WebView(ins.targetContext).apply { clearCache(true); destroy() } }
    }

    @After fun stop() = server.close()

    private fun httpDate(ms: Long) = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("GMT") }.format(Date(ms))

    private fun serve(s: Socket): Unit = s.use {
        val reader = s.getInputStream().bufferedReader()
        val path = reader.readLine()?.split(" ")?.getOrNull(1) ?: return
        while (reader.readLine()?.isNotEmpty() == true) {} // drain headers
        val now = System.currentTimeMillis()
        var status = "200 OK"; var type = "text/html"; var body = ""; var headers = ""
        when {
            path == "/" && failPages > 0 -> { pageHits.incrementAndGet(); failPages--; status = "503 Service Unavailable"; body = "restarting" }
            path == "/" -> {
                pageHits.incrementAndGet()
                body = "<html><head><script src=\"/start.$hash.js\"></script></head><body>page</body></html>"
                headers = "Date: ${httpDate(now)}\r\nLast-Modified: ${httpDate(now - 30L * 86_400_000)}\r\nETag: \"$hash\"\r\n"
            }
            path == "/start.$hash.js" -> { type = "application/javascript"; body = "document.title = '$hash';" }
            else -> { status = "404 Not Found"; body = "gone" }
        }
        val bytes = body.toByteArray()
        s.getOutputStream().apply {
            write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n$headers\r\n".toByteArray())
            write(bytes); flush()
        }
        Unit
    }

    /** Opens the page like the screensaver ([fresh]) or like a default WebView; returns the title once a script ran, or after [waitMs]. */
    private fun open(fresh: Boolean, waitMs: Long = 15_000, onOpen: (WebView) -> Unit = {}): String {
        lateinit var view: WebView
        ins.runOnMainSync {
            val ctx = ins.targetContext
            view = if (fresh) SaverWebClient(url).let { c -> fullWebView(ctx, url, c, noCache = true).apply { tag = c } } else fullWebView(ctx, url)
        }
        onOpen(view)
        var title = ""
        val end = System.currentTimeMillis() + waitMs
        while (System.currentTimeMillis() < end) {
            ins.runOnMainSync { title = view.title.orEmpty() }
            if (title == "aaa" || title == "bbb") break
            Thread.sleep(200)
        }
        ins.runOnMainSync { (view.tag as? SaverWebClient)?.stop(view); view.destroy() }
        return title
    }

    @Test fun defaultCacheReproducesTheBug() {
        assertEquals("aaa", open(fresh = false))
        hash = "bbb"
        assertNotEquals("bbb", open(fresh = false, waitMs = 5_000))
    }

    @Test fun screensaverShowsTheUpdatedPage() {
        assertEquals("aaa", open(fresh = true))
        hash = "bbb"
        assertEquals("bbb", open(fresh = true))
    }

    @Test fun failedPageIsRetriedUntilItLoads() {
        failPages = 2 // 5 s + 10 s of backoff
        assertEquals("aaa", open(fresh = true, waitMs = 30_000))
        assertEquals(3, pageHits.get())
    }

    @Test fun retriesStopWhenTheScreensaverCloses() {
        failPages = 100
        open(fresh = true, waitMs = 2_000)
        val hits = pageHits.get()
        Thread.sleep(8_000)
        assertEquals(hits, pageHits.get())
    }
}
