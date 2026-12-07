/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.connection

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Waits up to [timeoutMillis] for [hasBufferedInput] to report readable
 * bytes, WITHOUT reading anything. Returns `true` once input is
 * available (including on a last check at the deadline), `false` when
 * the window ends with nothing to read.
 *
 * Use it to put a time limit on "is a frame coming?" without putting a
 * time limit on the frame read itself. A blocking read under
 * `withContext(Dispatchers.IO)` cannot be interrupted by a coroutine
 * timeout: if it finishes after the deadline, `withContext` returns into
 * a cancelled coroutine and the decoded frame is thrown away. On a
 * [dev.bluehouse.bada.protocol.crypto.securemessage.SecureChannel] that
 * loss is silent, because the receive sequence number was already
 * counted (#353). Callers therefore gate on this function and, once it
 * returns `true`, read the frame with no timeout around the read, so a
 * frame whose bytes straddle the deadline is always delivered.
 *
 * Only the cancellable [delay] runs under the timeout, so nothing is
 * consumed from the stream when the window closes; an unread frame stays
 * buffered for the next reader.
 */
internal suspend fun awaitBufferedInput(
    timeoutMillis: Long,
    pollDelayMillis: Long,
    hasBufferedInput: () -> Boolean,
): Boolean =
    withTimeoutOrNull(timeoutMillis) {
        while (!hasBufferedInput()) {
            delay(pollDelayMillis)
        }
        true
    } ?: hasBufferedInput()
