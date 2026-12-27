import SwiftUI

extension View {
    /// Says why the notification of the alert `tap` does not open, and offers to try again unless it is gone.
    func tellsUnopenedAlert(of model: NotificationsModel?, tap: UUID?, retry: @escaping () -> Void) -> some View {
        modifier(UnopenedAlertMessage(model: model, tap: tap, retry: retry))
    }
}

private struct UnopenedAlertMessage: ViewModifier {
    let model: NotificationsModel?
    let tap: UUID?
    let retry: () -> Void

    /// Only the window that the tap came to tells of it.
    private var told: UnopenedAlert? { model?.unopenedAlert.flatMap { $0.tap == tap ? $0 : nil } }

    func body(content: Content) -> some View {
        content
            .alert(
                told?.isGone == true ? "Notification Not Available" : "Could Not Open Notification",
                // The buttons decide what comes next: trying again must not count as going on to the list.
                isPresented: Binding(get: { told != nil }, set: { _ in }), presenting: told
            ) { told in
                if !told.isGone {
                    Button("Try Again") {
                        model?.triesAgain()
                        retry()
                    }
                }
                Button(told.isGone ? "OK" : "Cancel", role: .cancel) { model?.putAway(told.tap) }
            } message: { told in
                Text(verbatim: told.reason)
            }
            .onDisappear { if let told { model?.putAway(told.tap) } }
    }
}
