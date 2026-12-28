package com.harmonichq.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The theme has its text styles whichever is loaded first. The status notification's chart loads the styles before any
 * screen loads the theme, and a time picker crashes on a theme with none (#377).
 */
@RunWith(AndroidJUnit4::class)
class ThemeLoadTest {
    @Test fun `loaded after the styles`() = assertStyles("HarmonicType", "ThemeKt")
    @Test fun `loaded before the styles`() = assertStyles("ThemeKt", "HarmonicType")

    private fun assertStyles(vararg order: String) {
        val fresh = Fresh(javaClass.classLoader!!)
        order.forEach { Class.forName("$PACKAGE.$it", true, fresh) }
        val type = fresh.loadClass("$PACKAGE.ThemeKt").getDeclaredField("Type").apply { isAccessible = true }.get(null) as Typography
        assertEquals(
            HarmonicType.run { listOf(Title, PanelTitle, Body, Secondary, Button, Tab, Label) }.map { it.fontSize to it.fontWeight },
            // Loaded with none, these are null, whatever their type says.
            type.run { listOf<Any?>(titleLarge, titleMedium, bodyLarge, bodyMedium, labelLarge, labelMedium, labelSmall) }.map { (it as TextStyle?)?.run { fontSize to fontWeight } },
        )
    }

    /** Loads the theme's own classes anew, as a process that has just started does. */
    private class Fresh(private val app: ClassLoader) : ClassLoader(app) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (!name.startsWith("$PACKAGE.")) return super.loadClass(name, resolve)
            return findLoadedClass(name) ?: app.getResourceAsStream(name.replace('.', '/') + ".class")!!.use { it.readBytes() }.let { defineClass(name, it, 0, it.size) }
        }
    }

    private companion object { const val PACKAGE = "com.harmonichq.ui.theme" }
}
