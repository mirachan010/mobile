# swift-developer: decisions on posts

- Do what the actions of a post do through `PostCommands` wherever they show (the row of actions, the strips behind a compact row, its long-press menu, VoiceOver), and carry a compact post's commands up to its row with the `PostCommandsKey` preference, never with an `if` around the row's content: only `PostView` knows whether a filtered post is folded, and a changed structure would reset that state (#246, 2026-12-25)
- Keep every tool of the composer in sight without scrolling, the content warning above all, and put the kinds of media behind one menu - the decider could not find the content warning (#365, 2027-01-02)
- Give `Text` a finished string for a time in another zone: both `\.timeZone` on a line of a row and the zone of its format style give way to the zone around the row once VoiceOver reads the row as one text - an event read 9:00 PM and showed 12:00 PM (#365, 2027-01-02)
