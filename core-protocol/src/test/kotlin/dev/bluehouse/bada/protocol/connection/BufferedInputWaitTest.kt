/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.connection

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BufferedInputWaitTest {
    @Test
    fun `returns true immediately when input is already buffered`() =
        runTest {
            assertThat(awaitBufferedInput(1_000, 50) { true }).isTrue()
            assertThat(currentTime).isEqualTo(0)
        }

    @Test
    fun `returns true once input shows up inside the window`() =
        runTest {
            val arrivalMillis = 300L
            val ready = awaitBufferedInput(1_000, 50) { currentTime >= arrivalMillis }
            assertThat(ready).isTrue()
            assertThat(currentTime).isLessThan(1_000)
        }

    @Test
    fun `returns false after the window when nothing arrives`() =
        runTest {
            assertThat(awaitBufferedInput(1_000, 50) { false }).isFalse()
            assertThat(currentTime).isEqualTo(1_000)
        }

    @Test
    fun `does a last check at the deadline so input landing between polls is not missed`() =
        runTest {
            // Polling every 400 ms inside a 1 s window never samples after 800 ms,
            // so only the final check at the deadline can see input at 900 ms.
            val ready = awaitBufferedInput(1_000, 400) { currentTime >= 900 }
            assertThat(ready).isTrue()
        }
}
