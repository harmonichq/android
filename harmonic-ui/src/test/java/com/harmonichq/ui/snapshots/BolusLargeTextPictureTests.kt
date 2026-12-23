package com.harmonichq.ui.snapshots

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.harmonichq.ui.now.KEYBOARD_TOP
import com.harmonichq.ui.now.Kind
import com.harmonichq.ui.now.LargeText
import com.harmonichq.ui.now.STATUS_BAR
import com.harmonichq.ui.raiseKeyboard
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The Bolus panel at large text (#292), as `mockups/now/bc9-large-text.png` A has it. The keyboard's room is left empty. Made-up values. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-night-xhdpi")
class BolusLargeTextPictureTests {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun entry_200() = panel(LargeText(Kind.Bolus, 2f), next = false)
    @Test fun compare_bolus200() = panel(LargeText(Kind.Bolus, 2f))
    @Test fun compare_bolusNoAnswer200() = panel(LargeText(Kind.Bolus, 2f, answered = false))
    @Test fun compare_correctionOff200() = panel(LargeText(Kind.Bolus, 2f), off = true)
    @Test fun compare_preBolus200() = panel(LargeText(Kind.PreBolus, 2f))
    @Test fun compare_finish200() = panel(LargeText(Kind.Finish, 2f))
    @Test fun compare_finishNoAnswer200() = panel(LargeText(Kind.Finish, 2f, answered = false))
    @Test fun compare_finishKeyboardClosed200() = panel(LargeText(Kind.Finish, 2f), keyboard = false)
    @Test fun compare_bolus130() = panel(LargeText(Kind.Bolus, 1.3f))
    @Test fun compare_finish130() = panel(LargeText(Kind.Finish, 1.3f))
    @Test fun compare_finishNoAnswer130() = panel(LargeText(Kind.Finish, 1.3f, answered = false))

    private fun panel(case: LargeText, next: Boolean = true, off: Boolean = false, keyboard: Boolean = true) {
        RuntimeEnvironment.setFontScale(case.scale)
        rule.setContent { case.Content() }
        case.enter(rule)
        if (off) rule.onNode(isToggleable() and hasText("Correction")).performClick()
        val dp = rule.density.density
        rule.raiseKeyboard(if (keyboard) ((780 - KEYBOARD_TOP) * dp).toInt() else 0, (STATUS_BAR * dp).toInt())
        if (next) case.next(rule)
        val name = Throwable().stackTrace.first { it.className == javaClass.name && it.methodName.contains('_') }.methodName
        val path = "src/test/snapshots/roborazzi/BolusLargeTextPictureTests/$name.png"
        File(path).parentFile?.mkdirs()
        rule.picture(path)
    }
}
