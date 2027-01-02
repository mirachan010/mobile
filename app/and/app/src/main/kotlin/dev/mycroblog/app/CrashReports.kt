package dev.mycroblog.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.google.firebase.FirebaseApp
import com.google.firebase.crashlytics.FirebaseCrashlytics
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.mycroblog.core.designsystem.ConfirmDialog
import javax.inject.Singleton

/** The reports that wait on the device. */
interface UnsentReports {
    /** Calls [found] when there are any. */
    fun check(found: () -> Unit)

    fun send()

    fun delete()
}

/**
 * The reports of crashes, which stay on the device until the person agrees to send them: the manifest turns the sending
 * of Crashlytics itself off. The app adds no user ID, key or log to a report. [unsent] is null in a build without the
 * settings of Firebase.
 */
class CrashReports(private val unsent: UnsentReports?) {
    private var checked = false

    /** Whether the person is to be asked about the reports of earlier crashes. */
    var asking by mutableStateOf(false)
        private set

    /** Looks for reports, once in a process as Crashlytics tells of them once: for a start that shows the app. */
    fun check() {
        if (checked) return
        checked = true
        unsent?.check { asking = true }
    }

    fun answer(send: Boolean) {
        asking = false
        if (send) unsent?.send() else unsent?.delete()
    }
}

@Composable
internal fun CrashReportDialog(reports: CrashReports) {
    if (!reports.asking) return
    ConfirmDialog(
        title = stringResource(R.string.crash_report_title),
        message = stringResource(R.string.crash_report_message),
        confirm = stringResource(R.string.crash_report_send),
        onConfirm = { reports.answer(send = true) },
        dismiss = stringResource(R.string.crash_report_decline),
        onDismiss = { reports.answer(send = false) },
    )
}

private class CrashlyticsReports(private val crashlytics: FirebaseCrashlytics) : UnsentReports {
    override fun check(found: () -> Unit) {
        crashlytics.checkForUnsentReports().addOnSuccessListener { if (it) found() }
    }

    override fun send() = crashlytics.sendUnsentReports()

    override fun delete() = crashlytics.deleteUnsentReports()
}

@Module
@InstallIn(SingletonComponent::class)
internal object CrashReportsModule {
    @Provides
    @Singleton
    fun crashReports(@ApplicationContext context: Context) = CrashReports(
        if (FirebaseApp.getApps(context).isEmpty()) null else CrashlyticsReports(FirebaseCrashlytics.getInstance()),
    )
}
