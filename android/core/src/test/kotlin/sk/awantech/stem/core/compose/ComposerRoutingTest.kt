package sk.awantech.stem.core.compose

import org.junit.Assert.assertEquals
import org.junit.Test
import sk.awantech.stem.core.compose.SendAction.Enqueue
import sk.awantech.stem.core.compose.SendAction.Learn
import sk.awantech.stem.core.compose.SendAction.Note
import sk.awantech.stem.core.compose.SendAction.Send
import sk.awantech.stem.core.compose.SendAction.Steer

class ComposerRoutingTest {
    /** An existing chat at rest with text typed, on a server that can queue. */
    private val idle = ComposerInputs(
        busy = false,
        canQueue = true,
        noteMode = false,
        sending = false,
        hasText = true,
        hasFiles = false,
        hasThread = true,
    )
    private val running = idle.copy(busy = true)

    private fun <T> check(expected: (ComposerInputs) -> T, rows: List<Pair<ComposerInputs, T>>) {
        rows.forEach { (inputs, value) -> assertEquals(inputs.toString(), value, expected(inputs)) }
    }

    @Test fun canSendRows() = check(
        ::canSend,
        listOf(
            idle to true, // Composer.swift:74
            idle.copy(hasText = false) to false, // Composer.swift:74
            idle.copy(hasText = false, hasFiles = true) to true, // Composer.swift:74
            idle.copy(sending = true) to false, // Composer.swift:74
            running.copy(canQueue = false) to false, // Composer.swift:74
            running.copy(canQueue = false, noteMode = true) to true, // Composer.swift:74
            running to true, // Composer.swift:74
            running.copy(hasText = false) to false, // Composer.swift:74
            running.copy(sending = true) to false, // Composer.swift:74
        ),
    )

    @Test fun queueingRows() = check(
        ::queueing,
        listOf(
            running to true, // Composer.swift:87
            idle to false, // Composer.swift:87
            running.copy(noteMode = true) to false, // Composer.swift:87
            running.copy(canQueue = false) to false, // Composer.swift:87
        ),
    )

    @Test fun sendAreaRows() = check(
        ::sendArea,
        listOf(
            idle.copy(noteMode = true) to SendArea.SaveNote, // Composer.swift:458
            running.copy(noteMode = true) to SendArea.SaveNote, // Composer.swift:441
            idle to SendArea.Send, // Composer.swift:458
            idle.copy(hasText = false) to SendArea.Send, // Composer.swift:447
            running.copy(canQueue = false) to SendArea.Stop, // Composer.swift:445
            running.copy(hasText = false) to SendArea.Stop, // Composer.swift:445
            running to SendArea.StopAndQueue, // Composer.swift:445
            running.copy(hasText = false, hasFiles = true) to SendArea.StopAndQueue, // Composer.swift:445
            running.copy(hasText = false, sending = true) to SendArea.StopAndQueue, // Composer.swift:445
            running.copy(canQueue = false, sending = true) to SendArea.Stop, // Composer.swift:445
        ),
    )

    @Test fun retractingTurnsSendAndQueueOff() = check(
        ::canSend,
        listOf(
            running.copy(retracting = true) to false,
            idle.copy(retracting = true) to false,
        ),
    )

    @Test fun retractingShowsStop() = check(
        ::sendArea,
        listOf(
            running.copy(retracting = true) to SendArea.Stop,
            idle.copy(retracting = true) to SendArea.Stop,
        ),
    )

    @Test fun steerOfferedFalseWithFiles() = check(
        ::steerOffered,
        listOf(
            running to true, // Composer.swift:498
            running.copy(hasFiles = true) to false, // Composer.swift:501
            idle to false, // Composer.swift:445
        ),
    )

    private data class Row(
        val text: String,
        val inputs: ComposerInputs,
        val steer: Boolean,
        val action: SendAction,
    )

    private fun checkRoute(vararg rows: Row) {
        rows.forEach { assertEquals(it.toString(), it.action, route(it.text, it.inputs, it.steer)) }
    }

    @Test fun routeRows() = checkRoute(
        Row("hello", idle, false, Send), // Composer.swift:551
        Row("hello", running.copy(noteMode = true), false, Note), // Composer.swift:520
        Row("/learn", idle.copy(noteMode = true), false, Note), // Composer.swift:520
        Row("hello", idle.copy(noteMode = true), true, Note), // Composer.swift:520
        Row("/learn", idle, false, Learn(null)), // Composer.swift:530
        Row("/learn  deploys ", idle, false, Learn("deploys")), // Composer.swift:531
        Row("/learn \t deploys\tnow", idle, false, Learn("deploys\tnow")), // Composer.swift:531
        Row("/learn \ndeploys", idle, false, Learn("\ndeploys")), // Composer.swift:531
        Row("\n /learn \n", idle, false, Learn(null)), // Composer.swift:515
        Row("/learn", running, true, Learn(null)), // Composer.swift:530
        Row("/learn", idle.copy(hasThread = false), false, Send), // Composer.swift:530
        Row("hello", running, true, Steer), // Composer.swift:550
        Row("hello", idle, true, Send), // Composer.swift:550
        Row("hello", running.copy(canQueue = false), true, Send), // Composer.swift:550
        Row("hello", running, false, Enqueue), // Composer.swift:551
    )

    @Test fun learnFocusTrimsUnicodeSpaces() = checkRoute(
        Row("/learn \u00A0deploys\u3000", idle, false, Learn("deploys")), // Composer.swift:531
        Row("/learn \u2007\ndeploys", idle, false, Learn("\ndeploys")), // Composer.swift:531
        Row("/learn deploys\n", idle, false, Learn("deploys")), // Composer.swift:515
        Row("\u00A0/learn\u00A0", idle, false, Learn(null)), // Composer.swift:515
        Row("/learn\u00A0deploys", idle, false, Send), // Composer.swift:530
    )

    @Test fun learnNeedsSpaceOrEnd() = checkRoute(
        Row("/learnx", idle, false, Send), // Composer.swift:530
        Row("x /learn", idle, false, Send), // Composer.swift:530
        Row("/learn\ndeploys", idle, false, Send), // Composer.swift:530
    )

    @Test fun slashSuggestionRows() {
        val both = listOf(SlashCommand.Note, SlashCommand.Learn)
        listOf(
            "/" to both, // Composer.swift:247
            "/no" to listOf(SlashCommand.Note), // Composer.swift:247
            "/le" to listOf(SlashCommand.Learn), // Composer.swift:247
            "/learn" to listOf(SlashCommand.Learn), // Composer.swift:247
            "/no x" to listOf(SlashCommand.Note), // Composer.swift:243
            "/ x" to both, // Composer.swift:243
            "/note x" to emptyList(), // Composer.swift:247
            "/learn " to emptyList(), // Composer.swift:247
            "/nope" to emptyList(), // Composer.swift:247
            "hello" to emptyList(), // Composer.swift:194
            " /note" to emptyList(), // Composer.swift:194
            "" to emptyList(), // Composer.swift:194
        ).forEach { (text, commands) -> assertEquals(text, commands, slashSuggestions(text)) }
        assertEquals(listOf("/note", "/learn"), both.map { it.command }) // Composer.swift:245
    }

    @Test fun notePrefixRows() {
        listOf(
            "//x" to "x", // Composer.swift:236
            "//" to "", // Composer.swift:236
            "///x" to "/x", // Composer.swift:238
            "/note x" to "x", // Composer.swift:233
            "/note " to "", // Composer.swift:233
            "/note  x\ny" to " x\ny", // Composer.swift:235
            "/note" to null, // Composer.swift:233
            "/notex" to null, // Composer.swift:233
            "/note\nx" to null, // Composer.swift:233
        ).forEach { (text, rest) -> assertEquals(text, rest, notePrefix(text)) }
    }

    @Test fun notePrefixOnlyAtStart() {
        listOf(
            "a //b" to null, // Composer.swift:236
            " //b" to null, // Composer.swift:236
            "a /note b" to null, // Composer.swift:233
        ).forEach { (text, rest) -> assertEquals(text, rest, notePrefix(text)) }
    }
}
