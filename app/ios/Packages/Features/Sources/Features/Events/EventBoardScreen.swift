import Domain
import SwiftUI

struct EventBoardScreen: View {
    let event: EventInfo
    let model: SocialModel
    @Environment(\.posting) private var posting

    /// The composer, when it writes for this account.
    private var writer: Posting? { posting?.account.id == model.account.id ? posting : nil }

    var body: some View {
        Group {
            if event.canReadBoard {
                SocialList(model: model, feed: .eventBoard(event.id)) { EmptyView() }
            } else {
                ContentUnavailableView("Board Unavailable", systemImage: "text.bubble")
            }
        }
        .navigationTitle("Event Board")
        .toolbar {
            if event.canWriteBoard, let writer {
                Button("Post to Board", systemImage: "square.and.pencil") { writer.openBoard(event.id) }
            }
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            VStack(spacing: 0) {
                if event.canReadBoard && !event.canWriteBoard {
                    Text("This board is read-only.")
                        .font(.footnote).foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity).padding(8).background(.bar)
                }
                if let writer {
                    OutboxRows(context: model.account.context, outbox: writer.outbox, eventID: event.id) {
                        model.touch(.eventBoard(event.id))
                    }
                }
            }
        }
    }
}
