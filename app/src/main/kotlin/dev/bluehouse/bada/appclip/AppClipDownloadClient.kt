// Copyright 2026 Bada contributors. Licensed under Apache-2.0.
@file:Suppress("MagicNumber", "ReturnCount", "TooGenericExceptionCaught")

package dev.bluehouse.bada.appclip

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.channels.SeekableByteChannel
import java.nio.charset.StandardCharsets

internal data class AppClipFile(
    val id: String,
    val name: String,
    val size: Long,
)

internal data class AppClipOffer(
    val sessionId: String,
    val files: List<AppClipFile>,
) {
    val totalBytes: Long get() = files.sumOf { it.size }
}

/**
 * Purpose: receive the native clip's bounded LocalSend v2 HTTP offer and file streams.
 * Invocation: AppClipHostService after authenticated bootstrap, then explicit Android acceptance.
 * Contract: binds to the owned hotspot address, contacts only the authenticated private IPv4 peer,
 * disables redirects by using the reference's fixed-length socket contract, and retains no secrets on disk.
 * Cancellation closes the active socket. Completion ACK is sent only after every destination commits.
 * Verification: protocol vectors, bounded parsing/socket tests and Android build; device flow is separate.
 */
internal class AppClipDownloadClient(
    private val peer: AppClipBootstrapResult,
    private val localAddress: String,
) : Closeable {
    @Volatile private var stopped = false

    @Volatile private var activeSocket: Socket? = null

    init {
        require(AppClipProtocol.isCanonicalPrivateIpv4(peer.peerIp))
        require(AppClipProtocol.isCanonicalPrivateIpv4(localAddress))
    }

    fun prepare(): AppClipOffer =
        request("POST", "/api/localsend/v2/prepare-download?pin=${encode(peer.downloadToken)}") { input, size ->
            require(size in 1..MAX_MANIFEST_BYTES) { "Invalid offer size" }
            val bytes = ByteArray(size.toInt())
            var offset = 0
            while (offset < bytes.size) {
                val count = input.read(bytes, offset, bytes.size - offset)
                if (count < 0) throw EOFException("Truncated offer")
                offset += count
            }
            decodeOffer(JSONObject(String(bytes, StandardCharsets.UTF_8)))
        }

    fun download(
        offer: AppClipOffer,
        file: AppClipFile,
        output: SeekableByteChannel,
        progress: (Long) -> Unit,
    ) {
        request("GET", filePath(offer, file)) { input, size ->
            require(size == file.size) { "File length differs from offer" }
            val buffer = ByteArray(64 * 1024)
            var received = 0L
            var lastProgress = 0L
            while (received < size) {
                val count = input.read(buffer, 0, minOf(buffer.size.toLong(), size - received).toInt())
                if (count < 0) throw EOFException("Truncated file")
                val bytes = ByteBuffer.wrap(buffer, 0, count)
                while (bytes.hasRemaining()) output.write(bytes)
                received += count
                if (received - lastProgress >= 1024 * 1024 || received == size) {
                    progress(received)
                    lastProgress = received
                }
            }
            if (input.read() != -1) throw IOException("File exceeds offered size")
        }
    }

    fun acknowledge(offer: AppClipOffer) {
        request("POST", "/api/bada/app-clip/v1/complete?sessionId=${encode(offer.sessionId)}") { _, size ->
            require(size == 0L) { "Invalid completion response" }
        }
    }

    fun decline(offer: AppClipOffer) {
        request("POST", "/api/localsend/v2/cancel?sessionId=${encode(offer.sessionId)}") { _, _ -> }
    }

    private fun filePath(
        offer: AppClipOffer,
        file: AppClipFile,
    ): String = "/api/localsend/v2/download?sessionId=${encode(offer.sessionId)}&fileId=${encode(file.id)}"

    private fun <T> request(
        method: String,
        target: String,
        consume: (InputStream, Long) -> T,
    ): T {
        check(!stopped) { "Transfer stopped" }
        return Socket().use { socket ->
            synchronized(this) {
                check(!stopped) { "Transfer stopped" }
                activeSocket = socket
            }
            try {
                socket.bind(InetSocketAddress(localAddress, 0))
                socket.connect(InetSocketAddress(peer.peerIp, peer.peerPort), 15_000)
                socket.soTimeout = 15_000
                val header =
                    "$method $target HTTP/1.1\r\nHost: ${peer.peerIp}:${peer.peerPort}\r\n" +
                        "Content-Length: 0\r\nConnection: close\r\n\r\n"
                socket.getOutputStream().write(header.toByteArray(StandardCharsets.US_ASCII))
                socket.getOutputStream().flush()
                val input = BufferedInputStream(socket.getInputStream())
                val response = readResponse(input)
                if (response.first !in listOf(200, 204)) throw IOException("Peer rejected request")
                consume(input, response.second)
            } finally {
                activeSocket = null
            }
        }
    }

    override fun close() {
        synchronized(this) {
            stopped = true
            runCatching { activeSocket?.close() }
            activeSocket = null
        }
    }

    internal companion object {
        const val MAX_MANIFEST_BYTES: Long = 128 * 1024

        fun decodeOffer(json: JSONObject): AppClipOffer {
            require(json.getJSONObject("info").optBoolean("badaCommitAck")) { "Incompatible App Clip" }
            val session = json.getString("sessionId")
            require(session.length in 1..128 && session.all { it.isLetterOrDigit() || it in "-_" })
            val source = json.getJSONObject("files")
            require(source.length() in 1..100) { "Invalid file count" }
            var total = 0L
            val files =
                source
                    .keys()
                    .asSequence()
                    .map { id ->
                        val file = source.getJSONObject(id)
                        val name = file.getString("fileName")
                        require(id.length in 1..128 && id == file.getString("id")) { "Invalid file identity" }
                        require(name.toByteArray(Charsets.UTF_8).size in 1..255)
                        require(
                            name != "." && name != ".." && name.none { it == '/' || it == '\\' || it.isISOControl() },
                        )
                        val rawSize = file.get("size")
                        require(rawSize is Number && rawSize !is Double && rawSize !is Float) { "Invalid file size" }
                        val size = rawSize.toLong()
                        require(size in 0..4L * 1024 * 1024 * 1024)
                        total += size
                        require(total <= 20L * 1024 * 1024 * 1024) { "Offer exceeds session limit" }
                        AppClipFile(id, name, size)
                    }.toList()
            return AppClipOffer(session, files)
        }

        @Suppress("CyclomaticComplexMethod", "ThrowsCount") // Fixed-length HTTP framing validates each field.
        fun readResponse(input: InputStream): Pair<Int, Long> {
            var bytes = 0

            fun line(): String {
                val value = StringBuilder()
                while (true) {
                    val next = input.read()
                    if (next < 0 || ++bytes > 8192) throw IOException("Invalid response headers")
                    if (next == 13) {
                        if (input.read() != 10 || ++bytes > 8192) throw IOException("Invalid response headers")
                        return value.toString()
                    }
                    if (next !in 32..126) throw IOException("Invalid response headers")
                    value.append(next.toChar())
                }
            }
            val status = line().split(' ')
            require(status.size >= 3 && status[0] == "HTTP/1.1") { "Invalid HTTP response" }
            val headers = mutableMapOf<String, String>()
            while (true) {
                val value = line()
                if (value.isEmpty()) break
                val colon = value.indexOf(':')
                require(colon > 0) { "Invalid response header" }
                require(headers.put(value.substring(0, colon).lowercase(), value.substring(colon + 1).trim()) == null)
            }
            require(headers["transfer-encoding"] == null) { "Unsupported response framing" }
            val size = headers["content-length"]?.toLongOrNull() ?: throw IOException("Missing response length")
            require(size >= 0) { "Invalid response length" }
            return (status[1].toIntOrNull() ?: throw IOException("Invalid HTTP status")) to size
        }

        private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}
