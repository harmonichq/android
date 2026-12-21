package com.harmonichq.ui.snapshots

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertTrue

/** A word ending a sentence: a letter, then ".", "!" or "?", then a space or the end. */
private val SentenceEnd = Regex("""\p{L}[.!?](\s|$)""")

/**
 * Pictures the screen at [path], once it is checked for sentences: no microcopy, the title, the
 * fields and the buttons say what a screen does (docs/design/harmonic-app.md). Only the
 * glossary's definitions are sentences by design ([definitions]). With [screen], every window is
 * checked and the whole screen pictured, for a dialog over a page.
 */
@OptIn(ExperimentalRoborazziApi::class)
internal fun ComposeTestRule.picture(path: String, definitions: Boolean = false, screen: Boolean = false) {
    if (!definitions) {
        val roots = if (screen) onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes() else listOf(onRoot(useUnmergedTree = true).fetchSemanticsNode())
        val sentences = roots.flatMap { it.texts() }.filter { SentenceEnd.containsMatchIn(it) }
        assertTrue("no microcopy, but $path shows: $sentences", sentences.isEmpty())
    }
    if (screen) captureScreenRoboImage(path) else onRoot().captureRoboImage(filePath = path)
}

private fun SemanticsNode.texts(): List<String> =
    config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text) +
        children.flatMap { it.texts() }
