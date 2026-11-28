// Copyright 2026 Bada contributors. Licensed under Apache-2.0.
package dev.bluehouse.bada.appclip

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class AppClipPhase { IDLE, STARTING, READY, OFFER, RECEIVING, RETRY, COMPLETED, FAILED }

internal data class AppClipState(
    val phase: AppClipPhase = AppClipPhase.IDLE,
    val message: String = "Start a private connection to receive photos and videos from an iPhone.",
    val offer: AppClipOffer? = null,
    val received: Long = 0,
)

/**
 * Purpose: process-only foreground-session handoff between host, UI and existing Type-4 NFC owner.
 * Invocation: host publishes redacted state; Activity observes it across rotation; NFC reads invitation.
 * Contract: invitation is separate from printable state, never persisted, and cleared before teardown.
 * Verification: source/state checks and Android build; physical NFC is a separate device gate.
 */
internal object AppClipSession {
    private val mutable = MutableStateFlow(AppClipState())
    val state = mutable.asStateFlow()

    @Volatile var invocationUrl: String? = null

    fun publish(value: AppClipState) {
        mutable.value = value
    }
}
