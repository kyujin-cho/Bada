/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.discovery.ble

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class BleScanStartBudgetTest {
    private var now = 0L
    private val budget = BleScanStartBudget(maxStarts = 5, windowMillis = 30_000L, nowMillis = { now })

    @Test
    fun `the first five starts in a window go ahead at once`() {
        repeat(5) {
            assertThat(budget.reserve()).isEqualTo(0L)
            now += 1_000L
        }
    }

    @Test
    fun `the sixth start waits until the first one leaves the window`() {
        repeat(5) {
            budget.reserve()
            now += 1_000L
        }

        // now = 5 s; the first start was at 0 s and leaves at 30 s.
        assertThat(budget.reserve()).isEqualTo(25_000L)
    }

    @Test
    fun `starts held back are spaced by the starts they wait for`() {
        budget.reserve()
        now = 2_000L
        repeat(4) { budget.reserve() }

        // Sixth waits for the start at 0 s, seventh for the first of
        // the four at 2 s.
        assertThat(budget.reserve()).isEqualTo(28_000L)
        assertThat(budget.reserve()).isEqualTo(30_000L)
    }

    @Test
    fun `starts older than the window no longer count`() {
        repeat(5) { budget.reserve() }
        now = 30_000L

        assertThat(budget.reserve()).isEqualTo(0L)
    }

    @Test
    fun `hasRoom leaves the requested number of starts free`() {
        repeat(2) { budget.reserve() }
        assertThat(budget.hasRoom(keepFree = 2)).isTrue()

        budget.reserve()
        assertThat(budget.hasRoom(keepFree = 2)).isFalse()
        assertThat(budget.hasRoom()).isTrue()
    }

    @Test
    fun `a refusal holds every start for one window`() {
        budget.reserve()
        now = 1_000L
        budget.noteRefused()

        assertThat(budget.hasRoom()).isFalse()
        assertThat(budget.reserve()).isEqualTo(30_000L)
        now = 31_000L
        assertThat(budget.hasRoom()).isTrue()
    }
}
