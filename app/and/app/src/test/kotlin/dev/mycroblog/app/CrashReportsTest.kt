package dev.mycroblog.app

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A report of a crash leaves the device only when the person says so, each time (#350). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CrashReportsTest {
    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun start(crashed: Boolean) {
        val reports = CrashReports(
            object : UnsentReports {
                override fun check(found: () -> Unit) {
                    calls += "check"
                    if (crashed) found()
                }

                override fun send() {
                    calls += "send"
                }

                override fun delete() {
                    calls += "delete"
                }
            },
        )
        compose.setContent { MaterialTheme { CrashReportDialog(reports) } }
        reports.check()
        // The activity was made again.
        reports.check()
        compose.waitForIdle()
    }

    private fun assertAsks(asks: Boolean) =
        compose.onAllNodesWithText("Send a crash report?").assertCountEquals(if (asks) 1 else 0)

    @Test
    fun miraBuildHasNoCrashReportingBackend() {
        val reports = CrashReportsModule.crashReports()
        compose.setContent { MaterialTheme { CrashReportDialog(reports) } }
        reports.check()
        compose.waitForIdle()
        assertAsks(false)
    }

    @Test
    fun nothingIsAskedWithoutACrash() {
        start(crashed = false)
        assertAsks(false)
        assertEquals(listOf("check"), calls)
    }

    @Test
    fun aReportIsSentOnlyAfterTheAnswer() {
        start(crashed = true)
        assertAsks(true)
        assertEquals(listOf("check"), calls)
        compose.onNodeWithText("Send").performClick()
        assertAsks(false)
        assertEquals(listOf("check", "send"), calls)
    }

    @Test
    fun aDeclinedReportIsDeleted() {
        start(crashed = true)
        compose.onNodeWithText("Don't send").performClick()
        assertAsks(false)
        assertEquals(listOf("check", "delete"), calls)
    }
}
