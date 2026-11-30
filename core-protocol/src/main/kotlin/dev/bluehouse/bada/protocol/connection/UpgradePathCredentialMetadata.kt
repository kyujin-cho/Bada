/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.protocol.connection

import dev.bluehouse.bada.protocol.medium.UpgradePathCredentials

internal fun UpgradePathCredentials.wifiDirectFrequencyMhzOrNull(): Int? =
    (this as? UpgradePathCredentials.WifiDirect)
        ?.frequency
        ?.takeIf { it != UpgradePathCredentials.WifiDirect.FREQUENCY_NOT_SET && it > 0 }
