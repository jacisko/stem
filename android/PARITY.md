# Parity with the iOS app

One row per file in `ios/Stem/`, with the milestone that ports it.

Milestone 1 is built and passed its checks on a Pixel 9 Pro XL on 2026-12-22, against a local Stem with the fake backend and against one with a real model. It is not yet checked against a real server over Tailscale.

From milestone 3, attachments, the other approval kinds, the composer's model, effort, Fast, Web and MDX controls, the chat queue with steering, the `/note` and `/learn` commands, and a new chat's persona chips and private switch are built. Folders and chat filing, pictures in replies, and stop and edit are built too, which completes milestone 3. Milestone 4 is built.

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
| `Markdown/MdxView.swift` | 4, done |
| `Markdown/MdxGallery.swift` | 4, done in debug builds only (preview screen for developers) |
| `Markdown/PhoneLinks.swift` | 1 |
| `Markdown/Components/DiagramView.swift` | 4, done |
| `Markdown/Components/MdxChart.swift` | 4, done |
| `Markdown/Components/MdxData.swift` | 1 (parsing for readable text); 4, done |
| `Markdown/Components/MdxDataViews.swift` | 4, done |
| `Markdown/Components/MdxFactChange.swift` | 5 (readable text until then) |
| `Markdown/Components/MdxFormHost.swift` | 4, done |
| `Markdown/Components/MdxInteractive.swift` | 4, done |
| `Markdown/Components/MdxProse.swift` | 4, done |
| `Models/Inbox.swift` | 1 |
| `Models/Share.swift` | 6 |
| `Models/Types.swift` | 1; model types done in 3; mail and sharing types in 5 and 6 |
| `Stores/AppModel.swift` | 1; composer controls, personas and private chats done in 3 |
| `Stores/ApprovalStore.swift` | 1; other kinds done in 3 (an MCP server edit is answered on another device) |
| `Stores/ChatListStore.swift` | 1; folders and chat filing done in 3 |
| `Stores/DraftStore.swift` | 1; attachments done in 3; note pictures done in 3; fetching reply pictures done in 3 |
| `Stores/InterStemStore.swift` | 5 |
| `Stores/MailStore.swift` | 5 |
| `Stores/PhoneDictation.swift` | not ported: the keyboard's voice typing is used |
| `Stores/PhoneVoice.swift` | not ported (realtime voice chat) |
| `Stores/ThreadStore.swift` | 1; queue and steering done in 3; reply pictures and stop and edit done in 3 |
| `Stores/VoiceEvents.swift` | not ported (realtime voice chat) |
| `Transport/Connection.swift` | 1 |
| `Transport/Credentials.swift` | 1 |
| `Transport/DemoServer.swift` | not ported (demo mode) |
| `Transport/JSONValue.swift` | 1 |
| `Transport/SSEParser.swift` | 1 |
| `Transport/StemClient.swift` | 1; upload done in 3 |
| `Views/ApprovalCard.swift` | 1; other kinds done in 3 (an MCP server edit is answered on another device) |
| `Views/ChatListView.swift` | 1; folder management and Move to folder done in 3 |
| `Views/Composer.swift` | 1; attachments done in 3 (pasting an image is left out); model, effort, Fast, Web and MDX controls done in 3; commands done in 3; Stop and edit message done in 3, offered also on a turn started on another device, as on iOS (`ThreadView.swift:99`, `Composer.swift:472`) |
| `Views/DictationViews.swift` | not ported: the keyboard's voice typing is used |
| `Views/MailViews.swift` | 5 |
| `Views/PairView.swift` | 1 |
| `Views/QueuedMessages.swift` | 1 (read-only rows); 3, done |
| `Views/ShareSheet.swift` | 6 |
| `Views/SplitLayout.swift` | not ported (split layout) |
| `Views/ThreadView.swift` | 1; persona chips and private chats done in 3; reply pictures and stop and edit done in 3 |

## Differences from iOS

Smaller differences in behaviour. The main list is in [README.md](README.md#differences-from-ios).

| Difference | Reason |
| --- | --- |
| A form's draft is kept under the turn's stable id (`runtimeTurnId`, else `turnId`, else the message id), not `turnId ?: id` | The real server changes `turnId` when a chat reloads, so the iOS key would bring a sent form back unsent |
| A failed web search change returns the switch to the server's value | iOS keeps the tapped value until the next refresh |
| The text that a field's Ask puts in the composer is built in `core` | It sits with the other texts that components write, under unit tests |
| Callout fills mix 9, 12, 12 and 10 % of info, warn, success and danger | The desktop's `.callout-*` backgrounds; iOS uses 10 % for all |
| A diagram is at most 16 000 dp tall, and a taller one is clipped | Compose cannot lay out very large heights; iOS has no ceiling |
| The hold menu on the queue Send button has no text preview above it | Material menus have no preview area |
| Queue row buttons are 48 dp touch targets | Android's minimum; iOS uses 30 pt |
| The queue Send button has a TalkBack "Steer now" action | Android has no hidden hint that a hold opens a menu |
| A message being queued is lost if Android kills the app before the server answers | Kept in memory only, as on iOS |
| A steering row in the queue has no dashed accent border and its icon does not pulse (iOS `QueuedMessages.swift:46`, `70-72`) | The accent icon and the caption already set the row apart |
| PNG and GIF note pictures over 1.5 MB are sent as they are, not turned into JPEG (iOS `DraftStore.swift:119-123`) | Attach-time shrinking covers photos; a picture over the server's 10 MB limit shows "Couldn't save that picture" |
| A new chat has no "In <folder>" line above the persona chips | Android has no folder line in the chat header yet |
| A failed approval answer always shows a long toast, and also shows on its card while it stays on screen, until the next try; this holds for all four kinds | iOS keeps one error for all cards and never clears it, and the card it belongs to may already be gone |
| Folder rows have a long press but no swipe (iOS swipes to Delete and Rename) | The long press and the bottom-bar menu cover the same actions |
| "Create and move" picks the new folder by name and parent, not the first new folder id | Another device may create a folder at the same moment |
| A failed folder call shows its error, and late list answers are dropped; iOS keeps one shared error and does not order the answers | A delayed reload must not undo a change the user has seen |
| A move to the chat's current folder sends nothing; iOS sends it | Each move turns off automatic filing for the chat |
| The picture cache holds at most 32 MB and a picture over 12 MB is refused; the iOS cache has no limit | Bounds memory use on a phone |
| A picture that fails shows the error and a Retry button, and a missing generated picture shows "Image not available"; iOS keeps showing a spinner | The user can see what happened and try again |
| The loading box of a generated picture has the picture's proportions when they are known; iOS uses a box 200 pt high | The reply does not jump when the picture arrives |
| A toast confirms "Saved to Photos"; iOS shows no confirmation | The save is otherwise invisible |
| Stop and edit decides between deleting the chat and rolling it back by the pulled-back turn's row in the server's history; iOS counts its local messages | A chat with other history is never deleted |
| Stop and edit stores the pulled-back message and the queued text in the chat's saved draft before it stops the reply; iOS keeps them in memory until the operation ends | The text is in the composer even if a call fails or the app is ended midway |
| The pulled-back message, typed text and queued text are joined; on iOS the message replaces the typed text | Typed text is not lost |
| The composer is locked while stop and edit runs: the field is read-only, and attaching, removing attachments, slash commands and ask are off. iOS leaves the field open and replaces its text when the call returns (`ThreadView.swift:284-289`) | Nothing changes under the operation; on iOS, text typed meanwhile is lost |
| A failed interrupt ends stop and edit with the chat unchanged; iOS ignores the error | The reply may still be running |
| Stop and edit first ends the checking of an unconfirmed send; iOS leaves the retry running | A pulled-back message must not be sent later |
| The new chat that replaces a deleted only-turn chat keeps private mode and the folder; on iOS it loses private mode | The user gets the same kind of chat back |
