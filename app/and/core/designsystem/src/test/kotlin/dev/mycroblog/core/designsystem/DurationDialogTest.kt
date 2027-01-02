package dev.mycroblog.core.designsystem

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Entering a time that no menu offers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DurationDialogTest {
    @get:Rule val compose = createComposeRule()

    private val confirmed = mutableListOf<Int>()
    private val count = compose.onNode(hasSetTextAction())
    private val ok get() = compose.onNodeWithText("OK")

    private fun open(minutes: Int, taken: List<Int> = emptyList()) = compose.setContent {
        MaterialTheme {
            DurationDialog("Time", minutes, 5..10_080, { "$it min" }, { confirmed += it }, {}, taken)
        }
    }

    @Test
    fun aTimeIsSaidInItsLargestWholeUnit() {
        val units = mapOf(
            5 to DurationUnit.MINUTES,
            90 to DurationUnit.MINUTES,
            60 to DurationUnit.HOURS,
            1_500 to DurationUnit.HOURS,
            1_440 to DurationUnit.DAYS,
            43_200 to DurationUnit.DAYS,
        )
        for ((minutes, unit) in units) assertEquals("$minutes", unit, DurationUnit.of(minutes))
    }

    @Test
    fun onlyAWholeTimeWithinTheLimitsIsOne() {
        val range = 5..43_200
        assertEquals(5, enteredMinutes("5", DurationUnit.MINUTES, range))
        assertEquals(43_200, enteredMinutes("30", DurationUnit.DAYS, range))
        assertEquals(43_200, enteredMinutes("720", DurationUnit.HOURS, range))
        for ((count, unit) in listOf(
            "4" to DurationUnit.MINUTES,
            "43201" to DurationUnit.MINUTES,
            "31" to DurationUnit.DAYS,
            "0" to DurationUnit.HOURS,
            "" to DurationUnit.DAYS,
            // As an Int of minutes this one would come round to a time within the limits.
            "2982617" to DurationUnit.DAYS,
            "99999999999" to DurationUnit.MINUTES,
        )) {
            assertNull("$count $unit", enteredMinutes(count, unit, range))
        }
    }

    @Test
    fun itOpensWithTheTimeThatIsSetAndTakesAnother() {
        open(120)
        count.assertTextContains("2")
        compose.onNodeWithText("Hours").assertIsSelected()
        count.performTextReplacement("3")
        compose.onNodeWithText("Days").performClick()
        ok.performClick()
        compose.runOnIdle { assertEquals(listOf(3 * 1_440), confirmed) }
    }

    @Test
    fun aTimeOutsideTheLimitsCannotBeTakenAndTheDialogNamesThem() {
        open(5)
        compose.onNodeWithText("5 min to 10080 min").assertExists()
        ok.assertIsEnabled()
        for (wrong in listOf("4", "10081", "")) {
            count.performTextReplacement(wrong)
            ok.assertIsNotEnabled()
        }
        count.performTextReplacement("10080")
        ok.performClick()
        compose.runOnIdle { assertEquals(listOf(10_080), confirmed) }
    }

    @Test
    fun aTimeThatIsThereAlreadyIsRefusedAndTheDialogSaysWhy() {
        open(5, taken = listOf(60))
        compose.onNodeWithText("Already chosen").assertDoesNotExist()
        count.performTextReplacement("60")
        compose.onNodeWithText("Already chosen").assertExists()
        ok.assertIsNotEnabled()
        count.performTextReplacement("1")
        compose.onNodeWithText("Hours").performClick()
        compose.onNodeWithText("Already chosen").assertExists()
        ok.assertIsNotEnabled()
    }
}
