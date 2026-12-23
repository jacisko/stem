# Parity with the iOS app

One row per file in `ios/Stem/`, with the milestone that ports it.

Milestone 1 is built and passed its checks on a Pixel 9 Pro XL on 2026-12-22, against a local Stem with the fake backend and against one with a real model. It is not yet checked against a real server over Tailscale.

| Milestone | Content |
| --- | --- |
| 1 | Pairing, chat list, chat, safe sending, readable replies, command approvals |
| 2 | Keyboard dictation check and first pull request |
| 3 | Other approval kinds and the rest of the composer |
| 4 | MDX components |
| 5 | Mail |
| 6 | Sharing |
| 7 | Push |

| iOS file | Milestone |
| --- | --- |
| `App/StemApp.swift` | 1; notification handling in 7 |
| `Info.plist` | 1 (`stem://` links) |
| `Stem.entitlements` | 7 |
| `Resources/Assets.xcassets` | 1 (app icon) |
| `Markdown/MarkdownBlocks.swift` | 1 |
| `Markdown/MarkdownView.swift` | 1 |
| `Markdown/MdxCopy.swift` | 1 |
| `Markdown/MdxTree.swift` | 1 |
| `Markdown/MdxView.swift` | 4 |
| `Markdown/MdxGallery.swift` | not ported (preview screen for developers) |
| `Markdown/PhoneLinks.swift` | 1 |
| `Markdown/Components/DiagramView.swift` | 4 |
| `Markdown/Components/MdxChart.swift` | 4 |
| `Markdown/Components/MdxData.swift` | 1 (parsing for readable text); 4 |
| `Markdown/Components/MdxDataViews.swift` | 4 |
| `Markdown/Components/MdxFactChange.swift` | 4 |
| `Markdown/Components/MdxFormHost.swift` | 4 |
| `Markdown/Components/MdxInteractive.swift` | 4 |
| `Markdown/Components/MdxProse.swift` | 4 |
| `Models/Inbox.swift` | 1 |
| `Models/Share.swift` | 6 |
| `Models/Types.swift` | 1; mail and sharing types in 5 and 6 |
| `Stores/AppModel.swift` | 1 |
| `Stores/ApprovalStore.swift` | 1; other kinds in 3 |
| `Stores/ChatListStore.swift` | 1 |
| `Stores/DraftStore.swift` | 1; attachments done in 3 |
| `Stores/InterStemStore.swift` | 5 |
| `Stores/MailStore.swift` | 5 |
| `Stores/PhoneDictation.swift` | not ported: the keyboard's voice typing is used |
| `Stores/PhoneVoice.swift` | not ported (realtime voice chat) |
| `Stores/ThreadStore.swift` | 1; queue and steering controls in 3 |
| `Stores/VoiceEvents.swift` | not ported (realtime voice chat) |
| `Transport/Connection.swift` | 1 |
| `Transport/Credentials.swift` | 1 |
| `Transport/DemoServer.swift` | not ported (demo mode) |
| `Transport/JSONValue.swift` | 1 |
| `Transport/SSEParser.swift` | 1 |
| `Transport/StemClient.swift` | 1; upload done in 3 |
| `Views/ApprovalCard.swift` | 1; other kinds in 3 |
| `Views/ChatListView.swift` | 1; folder management in 3 |
| `Views/Composer.swift` | 1; attachments done in 3 (pasting an image is left out); model and commands in 3 |
| `Views/DictationViews.swift` | not ported: the keyboard's voice typing is used |
| `Views/MailViews.swift` | 5 |
| `Views/PairView.swift` | 1 |
| `Views/QueuedMessages.swift` | 1 (read-only rows); 3 |
| `Views/ShareSheet.swift` | 6 |
| `Views/SplitLayout.swift` | not ported (split layout) |
| `Views/ThreadView.swift` | 1 |
