import Domain
import Foundation
import Testing

@MainActor
struct ShareInputTests {
    private func account(_ host: String) -> SignedInAccount {
        SignedInAccount(
            origin: URL(string: "https://\(host)")!, accountID: "1", username: "yuki", displayName: "Yuki")
    }

    @Test func sharingAcrossServersRequiresAnExplicitChoice() throws {
        let first = account("a.example")
        let second = account("b.example")
        var input = ShareInput(accounts: [first, second])
        #expect(throws: ShareInput.Failure.unsupported) { try input.add(text: "Bad\0data") }
        try input.add(text: "Shared text")
        #expect(input.account == nil)
        #expect(!input.canPost)
        input.accountID = second.id
        #expect(input.canPost)
        #expect(input.account == second)
        input.accountID = "unknown"
        #expect(!input.canPost)
    }

    @Test func switchingAccountsAppliesOnlyThatServersDefaults() throws {
        var first = account("a.example")
        first.postingDefaults = PostingDefaults(visibility: .public, language: "fr")
        var second = account("b.example")
        second.postingDefaults = PostingDefaults(visibility: .private, language: "de", requireDescription: true)
        var input = ShareInput(accounts: [first, second])
        input.accountID = first.id
        try input.add(text: "https://a.example/share?text=example")
        #expect(input.sharedLink?.text == "example")
        #expect(input.draft.language == "fr")
        input.accountID = second.id
        #expect(input.sharedLink == nil)
        #expect(input.draft.language == "de")
        #expect(input.draft.visibility == .private)
        input.draft.media = [DraftMedia(id: "file", name: "photo.jpg", mimeType: "image/jpeg")]
        #expect(!input.canPost)
        input.draft.media[0].description = "A photo"
        #expect(input.canPost)
    }

    @Test func aSharedPostTakesTheLanguageOfTheDeviceUntilOneIsChosen() {
        let device = LanguageNames.forNewPosts(nil)
        var first = account("a.example")
        first.postingDefaults = PostingDefaults(visibility: .public, language: "und")
        var second = account("b.example")
        second.postingDefaults = PostingDefaults(visibility: .public, language: "fr")
        #expect(ShareInput(accounts: [account("c.example")]).draft.language == device)
        var input = ShareInput(accounts: [first, second])
        #expect(input.draft.language == device)
        input.accountID = first.id
        #expect(input.draft.language == device)
        input.accountID = second.id
        #expect(input.draft.language == "fr")
        input.draft.language = "de"
        input.accountID = first.id
        #expect(input.draft.language == "de")
    }

    @Test func aPhotoNeedsNoCaptionButAnActiveAccount() throws {
        var expired = account("a.example")
        expired.needsSignIn = true
        let active = account("b.example")
        var input = ShareInput(accounts: [expired, active])
        #expect(input.account == active)
        let photo = DraftMedia(id: "copy", name: "file.JPG", mimeType: "image/jpeg")
        input.draft.media = [photo]
        try input.add(text: "   \n")
        #expect(input.canPost)
        input.draft.media = []
        #expect(input.obstacle == .empty)
        input.draft.media = [photo]
        input.draft.media = Array(repeating: photo, count: 5)
        #expect(!input.canPost)
        #expect(ShareInput(accounts: [expired]).account == nil)
    }

    @Test func whatKeepsAPostFromBeingSentIsNamed() throws {
        var writer = account("a.example")
        writer.postingDefaults = PostingDefaults(visibility: .public, limit: 10)
        var input = ShareInput(accounts: [writer, account("b.example")])
        try input.add(text: "0123456")
        #expect(input.obstacle == .account && input.remaining == nil)
        input.accountID = writer.id
        #expect(input.obstacle == nil && input.remaining == 3)
        input.draft.spoilerText = "1234"
        #expect(input.obstacle == .tooLong && input.remaining == -1)
        input.draft.spoilerText = ""
        input.draft.visibility = .direct
        #expect(input.obstacle == .recipient)
        input.draft.text = "@aki hey"
        #expect(input.obstacle == nil)
    }

    // MARK: The options of the composer (#359)

    private func question(_ options: [String] = ["Yes", "No"]) -> DraftPollSettings {
        var poll = DraftPollSettings()
        poll.options = options
        poll.minutes = 97
        return poll
    }

    private let photo = DraftMedia(id: "copy", name: "photo.jpg", mimeType: "image/jpeg")

    @Test func aPostHasAPollOrMedia() throws {
        var input = ShareInput(accounts: [account("a.example")])
        try input.add(text: "Tea?")
        #expect(input.mayHavePoll)
        input.draft.poll = question()
        #expect(input.canPost)
        input.draft.poll = question(["Yes", ""])
        #expect(input.obstacle == .poll)
        input.draft.poll = question(["Yes", "Yes"])
        #expect(input.obstacle == .poll)
        input.draft.poll = nil
        input.draft.media = [photo]
        #expect(!input.mayHavePoll && input.canPost)
        input.draft.poll = question()
        #expect(!input.canPost)
    }

    @Test func aTimeIsWithinTheLimitsOfTheServer() throws {
        var writer = account("a.example")
        var defaults = PostingDefaults(visibility: .public)
        defaults.minScheduleMinutes = 5
        defaults.maxScheduleDays = 30
        writer.postingDefaults = defaults
        var input = ShareInput(accounts: [writer])
        try input.add(text: "Later")
        #expect(input.scheduling == defaults)
        for (seconds, obstacle) in [(-60, .schedule), (120, .schedule), (600, nil), (31 * 86400, .schedule)]
            as [(Double, ShareInput.Obstacle?)]
        {
            input.scheduledAt = .now.addingTimeInterval(seconds)
            #expect(input.obstacle == obstacle)
        }
        input.scheduledAt = nil
        #expect(input.canPost)
    }

    @Test func anUnfinishedPostCanBeSavedAsADraft() throws {
        var writer = account("a.example")
        writer.postingDefaults = PostingDefaults(visibility: .public, limit: 10)
        var input = ShareInput(accounts: [writer, account("b.example")])
        try input.add(text: "Longer than the limit")
        #expect(!input.canSaveDraft, "no account is chosen")
        input.accountID = writer.id
        #expect(input.obstacle == .tooLong && input.canSaveDraft)
        input.draft.text = "Tea?"
        input.draft.poll = question(["Yes", ""])
        #expect(input.obstacle == .poll && input.canSaveDraft)
        input.draft.poll = nil
        input.draft.text = ""
        #expect(!input.canSaveDraft)
        input.draft.media = [photo]
        #expect(input.canSaveDraft)
    }

    @Test func whatIsHandedOverHasAllThatWasChosen() throws {
        var input = ShareInput(accounts: [account("a.example")])
        try input.add(text: "Look")
        input.draft.visibility = .public
        input.draft.spoilerText = "Food"
        input.draft.setRule(PostRule(automatic: .followers, manual: .everyone), for: .reply)
        input.draft.media = [photo]
        input.draft.media[0].description = "A cake"
        input.draft.media[0].focus = AttachmentFocus(x: 0.5, y: -0.25)
        func content(_ draft: PostDraft) -> PostDraft {
            var draft = draft
            draft.delivery = nil
            return draft
        }
        #expect(input.handedOver(saving: false).delivery == nil)
        #expect(input.handedOver(saving: true).delivery == .save)
        let time = Date.now.addingTimeInterval(7200)
        input.scheduledAt = time
        #expect(input.handedOver(saving: false).delivery == .schedule(time))
        #expect(input.handedOver(saving: true).delivery == .save)
        for saving in [true, false] { #expect(content(input.handedOver(saving: saving)) == input.draft) }
        input.draft.media = []
        input.draft.poll = question()
        for saving in [true, false] { #expect(content(input.handedOver(saving: saving)) == input.draft) }
    }

    @Test func closingAsksOnlyAboutWhatTheWriterAdded() throws {
        var input = ShareInput(accounts: [account("a.example"), account("b.example")])
        try input.add(text: "From the host")
        let shared = input.draft
        #expect(!input.hasWriting(beyond: shared))
        input.accountID = account("b.example").id
        #expect(!input.hasWriting(beyond: shared), "another account is no writing")
        let changes: [(inout PostDraft) -> Void] = [
            { $0.text += " and me" }, { $0.spoilerText = "Food" }, { $0.poll = self.question() },
        ]
        for change in changes {
            var written = input
            change(&written.draft)
            #expect(written.hasWriting(beyond: shared))
        }
    }

    @Test func aShareLinkLeavesWhatTheWriterAlreadyAdded() throws {
        var input = ShareInput(accounts: [account("a.example")])
        try input.add(text: "https://a.example/share?text=Hello&replyId=r")
        input.draft.spoilerText = "Food"
        input.draft.poll = question()
        input.draft.setRule(PostRule(automatic: .nobody), for: .reply)
        let time = Date.now.addingTimeInterval(7200)
        input.scheduledAt = time
        var linked = PostDraft(replyTo: "r")
        linked.text = "@aki Hello"
        input.adopt(linked)
        #expect(input.draft.replyTo == "r" && input.draft.text == "@aki Hello")
        #expect(input.draft.spoilerText == "Food" && input.draft.poll == question())
        #expect(input.draft.rules["reply"] == PostRule(automatic: .nobody))
        #expect(input.scheduledAt == time)
    }

    @Test func linksArePlainTextAndAppearOnce() throws {
        var input = ShareInput(accounts: [account("example.org")])
        let link = URL(string: "https://example.org/a?q=1#part")!
        try input.add(text: "A link\n\(link.absoluteString)")
        try input.add(link: link)
        try input.add(link: URL(string: "http://localhost:8791/b")!)
        #expect(input.draft.text == "A link\nhttps://example.org/a?q=1#part\nhttp://localhost:8791/b")
        #expect(input.canPost)
    }

    @Test(arguments: ["file:///private/file.jpg", "custom:send", "https://user:pw@my.example", "https:/broken"])
    func aURLAttachmentCannotSupplyAFileOrCredentials(_ address: String) {
        var input = ShareInput(accounts: [account("example.org")])
        #expect(throws: ShareInput.Failure.self) { try input.add(link: URL(string: address)!) }
        #expect(input.draft.text.isEmpty)
    }

    @Test func theStagingBudgetCoversAllFilesAndCannotOverflow() throws {
        let limit = 512 * 1024 * 1024
        let first = try ShareInput.totalBytes(staged: 0, adding: 300 * 1024 * 1024)
        #expect(try ShareInput.totalBytes(staged: first, adding: limit - first) == limit)
        #expect(throws: ShareInput.Failure.tooLarge) {
            try ShareInput.totalBytes(staged: first, adding: limit - first + 1)
        }
        #expect(throws: ShareInput.Failure.tooLarge) { try ShareInput.totalBytes(staged: first, adding: Int.max) }
        #expect(throws: ShareInput.Failure.unsupported) { try ShareInput.totalBytes(staged: 0, adding: 0) }
    }

    @Test func mediaTypesAreLimitedToUploadFormats() throws {
        #expect(try ShareInput.mimeType(forFileExtension: "JPEG") == "image/jpeg")
        #expect(try ShareInput.mimeType(forFileExtension: "m4a") == "audio/mp4")
        #expect(try ShareInput.mimeType(forFileExtension: "MOV") == "video/quicktime")
        #expect(throws: ShareInput.Failure.self) { try ShareInput.mimeType(forFileExtension: "pdf") }
    }
}
