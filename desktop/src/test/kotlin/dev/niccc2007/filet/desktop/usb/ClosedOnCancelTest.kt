package dev.niccc2007.filet.desktop.usb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class ClosedOnCancelTest {
    @Test
    fun `a read that ignores cancellation ends when its coroutine is cancelled`() = runBlocking {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            var ended = false
            val job = launch(Dispatchers.IO) {
                runCatching {
                    closedOnCancel { opened ->
                        Socket(server.inetAddress, server.localPort).use { s ->
                            opened(s)
                            s.getInputStream().read()
                        }
                    }
                }
                ended = true
            }
            delay(500)
            // if this takes 3 seconds we have a problem
            withTimeout(3_000) { job.cancel(); job.join() }
            assertTrue(ended)
        }
    }

    @Test
    fun `a read that ends by itself returns its value and closes nothing more`() = runBlocking {
        var closed = 0
        val v = closedOnCancel { opened -> opened(AutoCloseable { closed++ }); 7 }
        assertEquals(7, v)
        delay(200)
        assertEquals(0, closed)
    }
}
