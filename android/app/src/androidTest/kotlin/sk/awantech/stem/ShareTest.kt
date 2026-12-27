package sk.awantech.stem

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.StrictMode
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.storage.FileDraftStore
import sk.awantech.stem.storage.FileSendRecordStore
import sk.awantech.stem.storage.KeystoreCredentialStore
import sk.awantech.stem.ui.chat.NEW_CHAT_DRAFT
import java.io.File

/** Shares into the real activity. No server is needed: nothing is sent. */
@RunWith(AndroidJUnit4::class)
class ShareTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val app = context.applicationContext as StemApplication
    private val drafts get() = FileDraftStore(File(context.filesDir, "drafts"))
    private lateinit var vmPolicy: StrictMode.VmPolicy

    @Before
    fun setUp() {
        clean()
        // Otherwise a file address cannot even be put into an intent from here.
        vmPolicy = StrictMode.getVmPolicy()
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
    }

    @After
    fun tearDown() {
        StrictMode.setVmPolicy(vmPolicy)
        clean()
        restartModel()
    }

    @Test
    fun shareIntoNewChatKeepsText() {
        pair()
        drafts.save(NEW_CHAT_DRAFT, Draft("d1", "hello"))
        restartModel()

        ActivityScenario.launch<MainActivity>(share(image("one.png"), image("two.png"))).use {
            awaitChip("one.png")
            awaitChip("two.png")

            rule.onNodeWithText("hello").assertExists()
            assertEquals(listOf("one.png", "two.png"), drafts.load(NEW_CHAT_DRAFT)?.files?.map { it.name })
            assertEquals("hello", drafts.load(NEW_CHAT_DRAFT)?.text)
            assertTrue(FileSendRecordStore(File(context.filesDir, "sends")).all().isEmpty())
        }
    }

    @Test
    fun shareIntoOpenNewChatKeepsTextAndFiles() {
        pair()
        restartModel()

        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            rule.onNodeWithContentDescription(context.getString(R.string.new_chat_title)).performClick()
            rule.onNode(hasSetTextAction()).performTextInput("hello")
            val share = share(image("one.png"))
            scenario.onActivity { it.startActivity(share) }
            awaitChip("one.png")

            rule.onNode(hasSetTextAction()).performTextInput("!")
            rule.waitForIdle()

            assertEquals("hello!", drafts.load(NEW_CHAT_DRAFT)?.text)
            assertEquals(listOf("one.png"), drafts.load(NEW_CHAT_DRAFT)?.files?.map { it.name })
        }
    }

    @Test
    fun fileSchemeRefused() {
        val file = File(context.filesDir, "private.png").apply { writePng(this) }
        assertRefused(Uri.fromFile(file))
        file.delete()
    }

    @Test
    fun ownProviderRefused() {
        assertRefused(Uri.parse("content://${context.packageName}.logs/logs/any.png"))
    }

    @Test
    fun recreatedActivityDoesNotAddTwice() {
        pair()
        restartModel()

        ActivityScenario.launch<MainActivity>(share(image("one.png"))).use { scenario ->
            awaitChip("one.png")

            scenario.recreate()
            awaitChip("one.png")
            // An import runs off the main thread, which the rule does not wait for.
            Thread.sleep(1_000)

            assertEquals(1, drafts.load(NEW_CHAT_DRAFT)?.files?.size)
        }
    }

    @Test
    fun recreatedDuringImportAddsEachFileOnce() {
        pair()
        restartModel()

        ActivityScenario.launch<MainActivity>(share(image("one.png"), image("slow-two.png"))).use { scenario ->
            awaitChip("one.png")

            scenario.recreate()
            awaitChip("slow-two.png")
            // A second copy of the first file would come before the slow one, or else after this.
            Thread.sleep(1_000)

            assertEquals(listOf("one.png", "slow-two.png"), drafts.load(NEW_CHAT_DRAFT)?.files?.map { it.name })
            assertTrue(app.model.pendingShare.value.isEmpty())
        }
    }

    @Test
    fun withoutPairingDropsShare() {
        drafts.save(NEW_CHAT_DRAFT, Draft("d1", "hello"))
        restartModel()

        ActivityScenario.launch<MainActivity>(share(image("one.png"))).use {
            rule.onNodeWithText(context.getString(R.string.pair_title)).assertExists()

            assertTrue(app.model.pendingShare.value.isEmpty())
            assertEquals(Draft("d1", "hello"), drafts.load(NEW_CHAT_DRAFT))
        }
    }

    /** Shares [uri] and expects it to be turned down with a note and nothing added. */
    private fun assertRefused(uri: Uri) {
        pair()
        restartModel()

        ActivityScenario.launch<MainActivity>(share(uri)).use {
            val note = context.getString(R.string.attach_not_supported)
            rule.waitUntil(TIMEOUT_MS) { rule.onAllNodesWithText(note).fetchSemanticsNodes().isNotEmpty() }

            val remove = context.getString(R.string.remove_attachment, "")
            rule.onAllNodesWithContentDescription(remove.trim(), substring = true).assertCountEquals(0)
            assertEquals(null, drafts.load(NEW_CHAT_DRAFT))
        }
    }

    private fun awaitChip(name: String) {
        val remove = context.getString(R.string.remove_attachment, name)
        rule.waitUntil(TIMEOUT_MS) {
            rule.onAllNodesWithContentDescription(remove).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun share(vararg uris: Uri): Intent {
        val intent = Intent(context, MainActivity::class.java).setType("image/*")
        return if (uris.size == 1) {
            intent.setAction(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
        } else {
            intent.setAction(Intent.ACTION_SEND_MULTIPLE)
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris.toList()))
        }
    }

    /** A PNG offered by the test package's provider, as another app would offer it. */
    private fun image(name: String): Uri {
        val made = File(context.cacheDir, "share-test-$name").apply { writePng(this) }
        val uri = Uri.parse("content://sk.awantech.stem.test.images/$name")
        context.contentResolver.openOutputStream(uri, "wt")!!.use { out ->
            made.inputStream().use { it.copyTo(out) }
        }
        made.delete()
        return uri
    }

    private fun writePng(file: File) {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun pair() {
        // A name that never resolves, so that no server or port forward on the phone can answer. An
        // unreachable server keeps the pairing; one that refuses the made-up token would end it.
        KeystoreCredentialStore(context).save(Credentials("https://stem.invalid", "share-test", "share-test"))
    }

    /** The app reads its pairing and open screens when it starts, which was before this test. */
    private fun restartModel() = instrumentation.runOnMainSync {
        app.model.session.value?.close()
        app.onCreate()
    }

    private fun clean() {
        KeystoreCredentialStore(context).clear()
        listOf("drafts", "sends", "attachments").forEach { File(context.filesDir, it).deleteRecursively() }
        context.getSharedPreferences("stem", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
