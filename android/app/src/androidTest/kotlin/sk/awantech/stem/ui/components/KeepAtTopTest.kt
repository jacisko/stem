package sk.awantech.stem.ui.components

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeepAtTopTest {
    @get:Rule val rule = createComposeRule()

    private val rows = mutableStateListOf<String>().apply { addAll((1..40).map { "Row $it" }) }

    private fun show(state: LazyListState) {
        rule.setContent {
            KeepAtTop(state)
            LazyColumn(Modifier.height(400.dp), state = state) {
                items(rows, key = { it }) { Text(it, Modifier.height(50.dp)) }
            }
        }
    }

    @Test
    fun itemAddedAboveTheTopIsShown() {
        val state = LazyListState()
        show(state)
        rule.runOnIdle { rows.add(0, "Waiting card") }
        rule.waitForIdle()
        rule.onNodeWithText("Waiting card").assertIsDisplayed()
        assertEquals(0, state.firstVisibleItemIndex)
    }

    @Test
    fun scrolledListStaysWhereItIs() {
        val state = LazyListState()
        show(state)
        rule.runOnIdle { runBlocking { state.scrollToItem(10) } }
        rule.runOnIdle { rows.add(0, "Waiting card") }
        rule.waitForIdle()
        rule.onNodeWithText("Row 11").assertIsDisplayed()
        assertEquals(11, state.firstVisibleItemIndex)
    }

    @Test
    fun restoredPositionIsKept() {
        val state = LazyListState(firstVisibleItemIndex = 10)
        show(state)
        rule.waitForIdle()
        assertEquals(10, state.firstVisibleItemIndex)
        rule.onNodeWithText("Row 11").assertIsDisplayed()
    }
}
