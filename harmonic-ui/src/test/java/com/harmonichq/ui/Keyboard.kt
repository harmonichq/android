package com.harmonichq.ui

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertTrue

/** A keyboard that comes up 20 dp below the top of the focused [box] leaves the whole box in sight above it (#172). No window here moves by itself. */
fun AndroidComposeTestRule<*, ComponentActivity>.assertStaysAboveTheKeyboard(box: SemanticsNodeInteraction) {
    waitForIdle()
    val keyboard = box.fetchSemanticsNode().positionInRoot.y + 20 * density.density
    val height = onRoot().fetchSemanticsNode().size.height - keyboard
    raiseKeyboard(height.toInt())
    val node = box.fetchSemanticsNode()
    val shown = node.boundsInRoot
    assertTrue("$shown is not above $keyboard", shown.bottom <= keyboard + 1)
    assertTrue("$shown is not all of ${node.size}", shown.height >= node.size.height - 1)
}

/** A keyboard [height] px tall comes up, or with 0 goes, under a status bar [statusBar] px tall. */
fun AndroidComposeTestRule<*, ComponentActivity>.raiseKeyboard(height: Int, statusBar: Int = 0) {
    waitForIdle()
    runOnUiThread {
        val compose = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusBar, 0, 0))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, height))
            .setVisible(WindowInsetsCompat.Type.ime(), height > 0)
            .build()
        ViewCompat.dispatchApplyWindowInsets(compose, insets)
    }
    waitForIdle()
}
