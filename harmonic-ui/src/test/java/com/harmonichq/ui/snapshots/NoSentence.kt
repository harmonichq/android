package com.harmonichq.ui.snapshots

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onRoot
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertTrue

/** A word ending a sentence: a letter, then ".", "!" or "?", then a space or the end. */
private val SentenceEnd = Regex("""\p{L}[.!?](\s|$)""")

/**
 * How far a pixel's color may be from the golden's: 2 of 255 levels on every channel, or 5 on one. GitHub's
 * machine draws the soft edges of shapes up to 2 levels differently from the Mac's (#336).
 */
private val Compared = RoborazziOptions(compareOptions = RoborazziOptions.CompareOptions(imageComparator = SimpleImageComparator(maxDistance = 0.02f)))

/**
 * Pictures the screen at [path], once it is checked for sentences: no microcopy, the title, the
 * fields and the buttons say what a screen does (docs/design/harmonic-app.md). Only the
 * glossary's definitions are sentences by design ([definitions]), and the [asked] ones a locked page has. With [screen], every window is
 * checked and the whole screen pictured, for a dialog over a page.
 */
@OptIn(ExperimentalRoborazziApi::class)
internal fun ComposeTestRule.picture(path: String, definitions: Boolean = false, screen: Boolean = false, asked: Regex? = null) {
    if (!definitions) {
        val roots = if (screen) onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes() else listOf(onRoot(useUnmergedTree = true).fetchSemanticsNode())
        val sentences = roots.flatMap { it.texts() }.filter { SentenceEnd.containsMatchIn(it) && asked?.matches(it) != true }
        assertTrue("no microcopy, but $path shows: $sentences", sentences.isEmpty())
    }
    if (screen) captureScreenRoboImage(path, Compared) else onRoot().captureRoboImage(filePath = path, roborazziOptions = Compared)
}

private fun SemanticsNode.texts(): List<String> =
    config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        listOfNotNull(config.getOrNull(SemanticsProperties.EditableText)?.text) +
        children.flatMap { it.texts() }
