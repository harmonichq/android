package com.harmonichq.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick

/** Taps the gear, with its "!" or without. */
internal fun ComposeTestRule.openSettings() =
    onNode(hasContentDescription("Settings") or hasContentDescription("Settings, needs attention")).performClick()

/** Opens Devices the way he does from any tab: the gear, then its row. */
internal fun ComposeTestRule.openDevices() {
    openSettings()
    onNodeWithText("Devices").performClick()
}
