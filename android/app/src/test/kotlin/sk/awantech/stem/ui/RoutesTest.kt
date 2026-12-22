package sk.awantech.stem.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoutesTest {
    @Test
    fun savedRoundTrip() {
        listOf(
            Route.Chats,
            Route.Folder("f-1"),
            Route.Chat("abcd-1234"),
            Route.NewChat("f-1"),
            Route.NewChat(null),
            Route.Settings,
            Route.DictationLanguages,
        ).forEach { assertEquals(it, Route.fromSaved(it.saved())) }
    }

    @Test
    fun savedFormsAreStable() {
        assertEquals("thread:t1", Route.Chat("t1").saved())
        assertEquals("new:", Route.NewChat(null).saved())
        assertEquals("folder:f1", Route.Folder("f1").saved())
        assertEquals("settings", Route.Settings.saved())
    }

    @Test
    fun unreadableSavedRoutesAreDropped() {
        listOf("", "thread:", "folder:", "mail:abc", "nonsense").forEach { assertNull(it, Route.fromSaved(it)) }
    }

    @Test
    fun chatLinkParses() {
        assertEquals(Route.Chat("abcd-1234"), Route.fromLink("stem://chat/abcd-1234"))
        assertEquals(Route.Chat("abcd-1234"), Route.fromLink("STEM://Chat/abcd-1234"))
    }

    @Test
    fun badLinksAreRefused() {
        listOf(
            "stem://chat/x",
            "stem://mail/abcd",
            "https://chat/abcd",
            "stem://chat",
            "stem://chat/ab%20cd",
            "not a link",
        ).forEach { assertNull(it, Route.fromLink(it)) }
    }
}
