package dev.mycroblog.app

import androidx.browser.auth.AuthTabIntent
import dev.mycroblog.core.model.SignInFailure
import org.junit.Assert.assertEquals
import org.junit.Test

class SignInTabFailureTest {
    @Test
    fun aRedirectThatTheBrowserCannotVerifyIsNotAMissingBrowser() {
        assertEquals(SignInFailure.Unverified, signInTabFailure(AuthTabIntent.RESULT_VERIFICATION_FAILED))
        assertEquals(SignInFailure.Unverified, signInTabFailure(AuthTabIntent.RESULT_VERIFICATION_TIMED_OUT))
    }

    @Test
    fun aClosedTabIsACancelledSignIn() {
        assertEquals(SignInFailure.Cancelled, signInTabFailure(AuthTabIntent.RESULT_CANCELED))
    }

    @Test
    fun anAnswerThatSaysNothingIsAboutTheBrowser() {
        assertEquals(SignInFailure.NoBrowser, signInTabFailure(AuthTabIntent.RESULT_UNKNOWN_CODE))
    }
}
