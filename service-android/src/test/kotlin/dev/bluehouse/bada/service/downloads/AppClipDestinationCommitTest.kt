// Copyright 2026 Bada contributors. Licensed under Apache-2.0.
package dev.bluehouse.bada.service.downloads

import com.google.common.truth.Truth.assertThat
import com.google.location.nearby.connections.proto.OfflineWireFormatsProto.PayloadTransferFrame.PayloadHeader
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Path

/** Real temporary-file destination cleanup at the failed-publication boundary, before a sender ACK. */
class AppClipDestinationCommitTest {
    @Test
    fun `spool allocation failure discards the real pending destination`(
        @TempDir temp: Path,
    ) {
        val downloads = temp.resolve("downloads").toFile()
        val occupied = temp.resolve("not-a-directory").toFile().apply { writeText("occupied") }
        val factory = DownloadsWriterFactory.fromEnvironment(LegacyDownloadsEnvironment(downloads), occupied)
        val header =
            PayloadHeader
                .newBuilder()
                .setId(78)
                .setFileName("photo.jpg")
                .setTotalSize(0)
                .build()
        assertThrows(IOException::class.java) { factory.open(header) }
        assertThat(downloads.listFiles()).isEmpty()
        assertThat(factory.inFlightCount).isEqualTo(0)
    }

    @Test
    fun `stream allocation failure discards the real pending destination`(
        @TempDir temp: Path,
    ) {
        val downloads = temp.resolve("downloads").toFile()
        val real = LegacyDownloadsEnvironment(downloads)
        val failing =
            object : DownloadsEnvironment by real {
                override fun openOutputStream(destination: DownloadsEnvironment.Destination): java.io.OutputStream =
                    throw IOException("Stream open intentionally denied at the test boundary")
            }
        val factory = DownloadsWriterFactory.fromEnvironment(failing, temp.resolve("spool").toFile())
        val header =
            PayloadHeader
                .newBuilder()
                .setId(79)
                .setFileName("photo.jpg")
                .setTotalSize(0)
                .build()
        assertThrows(IOException::class.java) { factory.open(header) }
        assertThat(downloads.listFiles()).isEmpty()
        assertThat(factory.inFlightCount).isEqualTo(0)
    }

    @Test
    fun `publication failure discards the pending file and spool`(
        @TempDir temp: Path,
    ) {
        val downloads = temp.resolve("downloads").toFile()
        val real = LegacyDownloadsEnvironment(downloads)
        val failing =
            object : DownloadsEnvironment by real {
                override fun commit(
                    destination: DownloadsEnvironment.Destination,
                    lastModifiedTimestampMillis: Long,
                ): Unit = throw IOException("Publication intentionally denied at the test boundary")
            }
        val spool = temp.resolve("spool").toFile()
        val factory = DownloadsWriterFactory.fromEnvironment(failing, spool)
        val header =
            PayloadHeader
                .newBuilder()
                .setId(77)
                .setFileName("photo.jpg")
                .setTotalSize(3)
                .build()
        factory.open(header).use { it.write(ByteBuffer.wrap(byteArrayOf(1, 2, 3))) }
        assertThrows(IOException::class.java) { factory.commit(77) }
        assertThat(downloads.listFiles()).isEmpty()
        assertThat(spool.listFiles()).isEmpty()
        assertThat(factory.inFlightCount).isEqualTo(0)
    }
}
