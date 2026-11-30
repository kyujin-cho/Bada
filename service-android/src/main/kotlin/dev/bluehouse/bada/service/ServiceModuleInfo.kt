/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.service

/**
 * Marker object for the :service-android library. Real entry points
 * (foreground service in #21, notification surface in #22, MediaStore
 * writers in #23) replace this stub as they land.
 */
object ServiceModuleInfo {
    const val NAME: String = "Bada/service-android"
}
