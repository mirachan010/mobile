import FirebaseCore
import FirebaseCrashlytics
import Foundation

/// The reports of crashes, which Crashlytics keeps on the device until the person agrees to send them. Info.plist turns
/// its own sending off. The app adds no user ID, key or log to a report.
enum CrashReports {
    /// The values of the Firebase project, which only the builds of the Beta workflow have.
    private static let options: FirebaseOptions? = {
        let values = Bundle.main.object(forInfoDictionaryKey: "MycroblogFirebase") as? [String: String] ?? [:]
        guard let app = values["AppID"], let key = values["APIKey"], let project = values["ProjectID"],
            !app.isEmpty, !key.isEmpty, !project.isEmpty
        else { return nil }
        // The second part of an app ID is the number of the project.
        let parts = app.split(separator: ":")
        guard parts.count == 4 else { return nil }
        let options = FirebaseOptions(googleAppID: app, gcmSenderID: String(parts[1]))
        options.apiKey = key
        options.projectID = project
        return options
    }()

    /// Starts to record crashes. Without the values of the project no part of Firebase may be called.
    static func start() {
        guard let options else { return }
        FirebaseApp.configure(options: options)
    }

    /// Gives `ask` what answers for the reports of earlier crashes, when there are any. Crashlytics tells of them once in
    /// a launch, so this is for a launch that shows a window.
    static func check(ask: @escaping @MainActor (_ answer: @escaping (Bool) -> Void) -> Void) {
        guard options != nil else { return }
        Crashlytics.crashlytics().checkForUnsentReports { found in
            guard found else { return }
            MainActor.assumeIsolated {
                ask { send in
                    if send {
                        Crashlytics.crashlytics().sendUnsentReports()
                    } else {
                        Crashlytics.crashlytics().deleteUnsentReports()
                    }
                }
            }
        }
    }
}
