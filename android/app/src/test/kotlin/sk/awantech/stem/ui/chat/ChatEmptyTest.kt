package sk.awantech.stem.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatEmptyTest {
    @Test fun newChatEmptyShowsOnlyWhenNothingToShow() {
        assertTrue(showNewChatEmpty(isNewChat = true, hasThread = false, messageCount = 0, loading = false, working = false))
        assertFalse(showNewChatEmpty(isNewChat = true, hasThread = true, messageCount = 0, loading = false, working = false))
        assertFalse(showNewChatEmpty(isNewChat = true, hasThread = false, messageCount = 1, loading = false, working = false))
        assertFalse(showNewChatEmpty(isNewChat = true, hasThread = false, messageCount = 0, loading = true, working = false))
        assertFalse(showNewChatEmpty(isNewChat = false, hasThread = false, messageCount = 0, loading = false, working = false))
        assertFalse(showNewChatEmpty(isNewChat = true, hasThread = false, messageCount = 0, loading = false, working = true))
    }
}
