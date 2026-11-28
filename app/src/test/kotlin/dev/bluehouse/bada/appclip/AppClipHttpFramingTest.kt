// Copyright 2026 Bada contributors. Licensed under Apache-2.0.
package dev.bluehouse.bada.appclip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

/** Exercises the native clip's fixed-length HTTP contract, not a simulated phone transfer. */
class AppClipHttpFramingTest {
    @Test
    fun readsEmptyCommitAcknowledgement() {
        val input = bytes("HTTP/1.1 204 No Content\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
        assertEquals(204 to 0L, AppClipDownloadClient.readResponse(input))
    }

    @Test
    fun rejectsDuplicateLengthsAndChunkedFraming() {
        assertThrows(IllegalArgumentException::class.java) {
            AppClipDownloadClient.readResponse(
                bytes("HTTP/1.1 200 OK\r\nContent-Length: 1\r\nContent-Length: 2\r\n\r\n"),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            AppClipDownloadClient.readResponse(
                bytes("HTTP/1.1 200 OK\r\nContent-Length: 1\r\nTransfer-Encoding: chunked\r\n\r\n"),
            )
        }
    }

    @Test
    fun rejectsTruncatedHeaders() {
        assertThrows(IOException::class.java) {
            AppClipDownloadClient.readResponse(bytes("HTTP/1.1 200 OK\r\nContent-Length: 5"))
        }
    }

    private fun bytes(value: String): ByteArrayInputStream = ByteArrayInputStream(value.toByteArray(Charsets.US_ASCII))
}
