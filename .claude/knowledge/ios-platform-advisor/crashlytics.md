# Firebase Crashlytics without Analytics (firebase-ios-sdk 13.3.0, from source)

S = <https://github.com/firebase/firebase-ios-sdk/blob/13.3.0>; all checked 2027-01-02

- Collection off (plist FirebaseCrashlyticsCollectionEnabled=false): no settings fetch, Installations call or upload until sendUnsentReports; setCrashlyticsCollectionEnabled is sticky and beats the plist -> never call it [S/Crashlytics/Crashlytics/Controllers/FIRCLSReportManager.m, S/Crashlytics/Crashlytics/DataCollection/FIRCLSDataCollectionArbiter.m]
- Sessions logs and fetches nothing while every subscriber has collection off [S/FirebaseSessions/Sources/FirebaseSessions.swift]
- send/delete act once per process and leave collection off; checkForUnsentReports answers once per process (later calls: false); unsent reports stay on disk (max 4) until answered, non-fatals count [S/Crashlytics/Crashlytics/Controllers/FIRCLSReportManager.m, FIRCLSExistingReportManager.m]
- didCrashDuringPreviousExecution's marker is deleted by whichever launch reads it, background ones too -> prompt from checkForUnsentReports [S/Crashlytics/Crashlytics/FIRCrashlytics.m]
- Completion runs on main (FBLPromise); FirebaseApp/Crashlytics are not Sendable-annotated [S/Crashlytics/Crashlytics/Public/FirebaseCrashlytics/FIRCrashlytics.h]
- Configure in code needs googleAppID, gcmSenderID, apiKey (39 chars, starts A), projectID, else Installations raises at configure -> without values, call no Firebase API [S/FirebaseInstallations/Source/Library/FIRInstallations.m]
- Core, Crashlytics, Installations, Sessions link no app delegate swizzler and register no APNs [S/Package.swift]
- get-started says add -ObjC; SwiftPM docs require it for Analytics only [https://firebase.google.com/docs/crashlytics/ios/get-started, S/SwiftPackageManager.md]
- upload-symbols takes `-ai <app id> -p ios <dSYMs>` without GoogleService-Info.plist and has no credential flag; SwiftPM path SourcePackages/checkouts/firebase-ios-sdk/Crashlytics/upload-symbols [upload-symbols --help at 13.3.0, S/SwiftPackageManager.md]
- SDK manifests: Crashlytics CrashData + OtherDiagnosticData (app functionality), Installations and GoogleDataTransport OtherDiagnosticData (analytics); none linked or tracking, none Device ID [S/Crashlytics/Resources/PrivacyInfo.xcprivacy and siblings]
