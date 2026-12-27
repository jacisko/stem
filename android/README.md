# Stem for Android

A native Android port of the iPhone app in `ios/`. Ported from Stem 0.8.1 (`v0.8.1`).

Milestone 1 is built: pairing, the chat list with folders, settings and unpairing, the chat screen with streaming, Send and Stop, safe sending, readable replies and command approvals. From milestone 3, attachments (photos, camera shots and PDFs, added with the "+" button or through Android's Share menu), the other approval kinds (MCP servers, custom instructions, skills), the composer's model, effort, Fast, Web and MDX controls, the chat queue with steering, the `/note` and `/learn` commands, and a new chat's persona chips and private switch are built. So are folders (create, rename and delete, and Move to folder for a chat), pictures in replies (generated and web ones, with Save to Photos and Share) and Stop and edit message (hold Stop), which completes milestone 3. A saved picture goes to `Pictures/Stem` and needs no storage permission. Milestone 4 is built: replies draw their components (callouts, steps, tabs, tables, stats, comparisons, charts, quizzes, forms, reply buttons and diagrams). [PARITY.md](PARITY.md) lists what is planned for each iOS file.

There are two modules. `core` is plain Kotlin with no Android dependency, and `app` is the Android app. It needs Android 13 or later.

## Build

You need a JDK (the one bundled with Android Studio works) and the Android SDK. Point Gradle at the SDK with `ANDROID_HOME`, or with `sdk.dir` in `android/local.properties`. Run these from `android/`. On Windows use `.\gradlew.bat` in place of `./gradlew`.

The app packages the two diagram libraries, pele and DOMPurify, from the repo's `node_modules`. Run `npm ci` in the repo root (Node 24 or newer) on the computer that builds, before the first build and after the root `package-lock.json` changes.

```
./gradlew :app:assembleDebug :app:lintDebug
./gradlew :app:installDebug
```

## Test

```
./gradlew :core:test
./gradlew :app:testDebugUnitTest
./gradlew :app:connectedDebugAndroidTest
```

The first two run on the computer, the last on a connected phone.

### Against a local Stem

Never test against your real server. Run a separate Stem with the scripted fake backend and its own state folder, from the repo root after `npm run build`:

```
STEM_E2E=1 STEM_STATE_DIR=$HOME/stem-test-state STEM_SERVER_PORT=18099 node dist/main/server.js
adb reverse tcp:18099 tcp:18099
STEM_STATE_DIR=$HOME/stem-test-state node dist/main/server.js pair --label "Test phone"
```

The last command prints a pairing code. In the debug app, enter `http://127.0.0.1:18099` and the code.

A message that contains a marker makes the fake backend act it out, for example `[e2e:slow]` (a slow reply), `[e2e:hang]` (a reply that runs until stopped), `[e2e:slowstart]` (a start that takes 2.5 s) and `[e2e:exec]` (a command that needs approval). The full list is in `src/server/backend/fake.ts`.

For `[e2e:exec]` to show an approval card, set the approval mode to `manual`. Stop the server, then in `$HOME/stem-test-state/settings.json` set:

```json
"exec": { "approvalMode": "manual" }
```

Keep the other keys of `exec`. The values are `assisted` (the default: allowlist, then a model judges, then a card), `manual` (allowlist, then a card) and `yolo` (no card).

The fake backend differs from a real one in ways that show up in the app:

- Its replies carry no `runtimeTurnId`, so after a lost send the app says "Stem received this but did not finish" even when the reply arrived. With a real model the reply is found.
- Chats live in memory, but titles are saved by thread ID. After a restart it numbers threads from 1 again, so a new chat can show an old chat's title.

To test with a real model, run a second Stem on another port with its own state folder, sign it in to a provider (the server-only Stem has no screen for this; call the `auth:providerLogin` RPC with `["anthropic"]` and open the link it sends as an `auth:event` on `/events`), and pair the phone with it the same way. It uses your provider's quota.

## Variants and signing

| Variant | App ID | Server address |
| --- | --- | --- |
| `debug` | `stem.applicationId` plus `.debug` | HTTPS, and HTTP to `127.0.0.1` or `localhost` |
| `release` | `stem.applicationId` | HTTPS only |

`stem.applicationId` defaults to `sk.awantech.stem.dev`.

To sign `release`, set all four properties in your own Gradle settings (`~/.gradle/gradle.properties`), never in the repo:

```
stem.signing.storeFile=/path/to/your.keystore
stem.signing.storePassword=...
stem.signing.keyAlias=...
stem.signing.keyPassword=...
```

Without them `./gradlew :app:assembleRelease` builds an unsigned APK.

An older build ignores the files of unsent messages and drafts and may send the text alone. Send or discard messages with files before installing an older build.

An older build drops a saved draft's persona and private choice and may send the text without them. Send or discard such drafts before installing an older build.

## Pair

Pairing works like the iPhone app's:

1. On a computer connected to your Stem server, open Settings, Server, Devices, Pair a phone.
2. On the phone, scan the QR code, open the `stem://pair` link, or type the address and code.
3. Check the server's host name and confirm.

## Look

Colours come from `src/renderer/styles.css`, light and dark following the system. `PaletteParityTest` fails when the app and that file differ, and names the token. Change the token in `app/src/main/kotlin/sk/awantech/stem/ui/theme/Palette.kt`; for `content`, change it in both `app/src/main/res/values*/colors.xml` too.

Shapes, type and sizes follow Android. The Material shapes (8, 12, 16, 20 and 28 dp) are in `ui/theme/StemTheme.kt`. Shared components are in `ui/components/`.

Outside `ui/theme/`, do not hard-code colours, corner radii or text sizes. `HardcodedStyleTest` enforces this.

Icons are Lucide 0.468.0 as vector drawables. The licence is in `app/src/main/res/raw/lucide_license.txt`, and the app shows it under Settings, About, Licences.

To take light and dark screenshots on a connected phone:

```
adb shell cmd uimode night no
adb exec-out screencap -p > light.png
adb shell cmd uimode night yes
adb exec-out screencap -p > dark.png
```

Windows PowerShell 5 corrupts the file on `>`, so run these in `cmd` or a POSIX shell.

## Differences from iOS

| Difference | Reason |
| --- | --- |
| Unsettled sends are saved to disk | Android may end the app at any time |
| The app checks the server before it resends, and resends only with a live event stream | Fewer double runs after a server restart |
| 502, 503, 504 and foreign answers count as "unknown" | A proxy error does not prove that Stem did nothing |
| The confirmation "I'll remember that" stays visible while the chat is open | iOS shows it and then drops it when it reloads the history |
| Late history answers are dropped | They could overwrite newer messages |
| No draft prefetch | It can send unsent text to the AI provider |
| No in-app mic: dictate with the keyboard's mic | Android gives apps no way to start the keyboard's mic, and the keyboard's own languages work |
| Release builds do not allow plain HTTP at all | iOS allows it to the phone itself, which only testing needs |
| Warm desktop palette instead of iOS system colours | The app matches Stem on the desktop |
| Lucide icons instead of SF Symbols | SF Symbols are licensed for Apple platforms only |
| No tab bar | Android has no Mail feature |
| Chat list: search, New chat and the menu are at the bottom | Reach with one thumb on a large phone |
| Approvals and unsent sends are hidden while searching | Keeps the few results near the field |
| Photos are shrunk to 2000 px and lose their location | Smaller upload; location is not sent |
| PDFs can be sent as page images | The server reads only a PDF's text, so scans need it |
| A message with files is not resent on its own | The user decides; Send again keeps the turn id |
| Asks before uploading more than 20 MB on a metered network | Limits mobile data use |
| A fact change shows as readable text | Its view comes with mail |
| The answer bar finds its form from the replies and saved drafts, not from forms that register when shown; a form in a closed Collapsible or a later Tab joins once it has been shown, as on iOS | A registered form would be lost on rotation once scrolled off screen |
| A quiz or form locks when its send has started, not at the tap | The send can be refused before it starts |
| A refused send from a quiz, form or reply button shows Android's refusal notice, without Edit | The notice replaces the iOS banner; the text is dropped as on iOS |
| A diagram that fails, or takes the renderer down, stays a code block for the rest of the session | Reopening the chat would fail again |
| While a reply streams, unfinished tags are trimmed | No half-written tags on screen |
| Charts are drawn with Vico, not Swift Charts | Android has no built-in chart library |
| The diagram scripts are loaded by a fixed page from the app's assets, not injected | The web view gets a real origin, so its policy and message channel can be limited to it |
| An MCP edit request cannot be answered on the phone; the card keeps the title "Remove an MCP server?" and says "Answer it on another device." | iOS shows Allow under that title, while Allow on an edit applies a patch, not a removal |

[PARITY.md](PARITY.md#differences-from-ios) lists smaller differences in behaviour.

To dictate, tap the message field, then the mic on your keyboard if it has one. The keyboard turns speech into text and decides where the audio goes; the app gets only the text, and Stem gets it when you tap Send.
