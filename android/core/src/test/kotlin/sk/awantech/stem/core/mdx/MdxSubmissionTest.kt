package sk.awantech.stem.core.mdx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MdxSubmissionTest {
    private val source = """
        <Form prompt="Answers to the memory check">
        <Field type="choice" name="q1" label="Where?" hint="A hint." other="true">
        <Option>Home</Option>
        <Option>Work</Option>
        </Field>
        <Field name="q2" label="Which projects?" multiple="true">
        <Option>Join</Option>
        <Option>joinvc</Option>
        </Field>
        <Field name="q3" label="Notes" type="textarea" />
        </Form>
    """.trimIndent()

    private val form = ReplyNodes.of(source).filterIsInstance<ReplyNode.Component>()
        .map { it.spec }.filterIsInstance<ComponentSpec.Form>().single()

    private val fields = form.fields

    private val questions = listOf(
        ComponentSpec.Question("Capital of France?", listOf("Paris", "Lyon"), "Paris"),
        ComponentSpec.Question(null, listOf(" 3 ", "4"), "4"),
    )

    @Test
    fun askPrefixIsExact() {
        assertEquals("About “Where?”: ", MdxSubmission.askPrefix("Where?"))
    }

    @Test
    fun quizAllRightWithTopic() {
        assertEquals(
            "I took the Geography quiz and scored 2/2.\n" +
                "I got them all right — anything else worth knowing about Geography?",
            MdxSubmission.quizResult("Geography", questions, mapOf(0 to "Paris", 1 to "4")),
        )
    }

    @Test
    fun quizAllRightWithoutTopic() {
        assertEquals(
            "I took the quiz and scored 2/2.\n" +
                "I got them all right — anything else worth knowing about this topic?",
            MdxSubmission.quizResult(null, questions, mapOf(0 to "Paris", 1 to "4")),
        )
        // An empty topic is left out of the first line only.
        assertEquals(
            "I took the quiz and scored 2/2.\nI got them all right — anything else worth knowing about ?",
            MdxSubmission.quizResult("", questions, mapOf(0 to "Paris", 1 to "4")),
        )
    }

    @Test
    fun quizSomeWrong() {
        assertEquals(
            "I took the Geography quiz and scored 0/2.\n" +
                "I got these wrong:\n" +
                "- \"Capital of France?\" — I answered \"Lyon\" (correct: \"Paris\").\n" +
                "- \"Question 2\" — I answered \"3\" (correct: \"4\").\n" +
                "Please explain the ones I missed.",
            MdxSubmission.quizResult("Geography", questions, mapOf(0 to "Lyon", 1 to " 3 ")),
        )
    }

    @Test
    fun quizUnpickedAndNoAnswerGiven() {
        assertEquals(
            "I took the quiz and scored 0/1.\n" +
                "I got these wrong:\n" +
                "- \"Why?\" — I answered \"(no answer)\" (correct: \"\").\n" +
                "Please explain the ones I missed.",
            MdxSubmission.quizResult(null, listOf(ComponentSpec.Question("Why?", listOf(""), null)), emptyMap()),
        )
    }

    @Test
    fun pickComparedTrimmedLowercase() {
        assertTrue(MdxSubmission.isRight("  PaRis\n", "paris "))
        assertFalse(MdxSubmission.isRight("Lyon", "Paris"))
    }

    @Test
    fun answerTextMatchesTheDesktop() {
        val d = FormDraft(
            values = mapOf("q1" to listOf(FormDraft.OTHER), "q2" to listOf("Join", "joinvc")),
            others = mapOf("q1" to " Ivka's flat "),
        )
        assertEquals(2, d.answered(fields))
        assertEquals(
            "Answers to the memory check\n- Where?: Ivka's flat\n- Which projects?: Join, joinvc\n- Notes: (skipped)",
            MdxSubmission.formAnswers("Answers to the memory check", fields, d),
        )
        assertEquals("- Where?: (skipped)", MdxSubmission.formAnswers(null, fields.take(1), FormDraft()))
        assertEquals("- Where?: (skipped)", MdxSubmission.formAnswers("", fields.take(1), FormDraft()))
    }

    @Test
    fun formMultiChoice() {
        val d = FormDraft(
            values = mapOf("q2" to listOf("Join", FormDraft.OTHER, "joinvc")),
            others = mapOf("q2" to "  "),
        )
        assertEquals("Join, joinvc", d.answer(fields[1]))
    }

    @Test
    fun formOther() {
        val d = FormDraft(values = mapOf("q1" to listOf(FormDraft.OTHER)), others = mapOf("q1" to " Cafe\n"))
        assertEquals("- Where?: Cafe", MdxSubmission.formAnswers(null, fields.take(1), d))
        // Typed text counts only while "Other…" is picked.
        assertEquals("Home", d.copy(values = mapOf("q1" to listOf("Home"))).answer(fields[0]))
    }

    @Test
    fun formSkipped() {
        val d = FormDraft(values = mapOf("q3" to listOf(" \n ")))
        assertEquals(0, d.answered(fields))
        assertEquals("- Notes: (skipped)", MdxSubmission.formAnswers(null, fields.drop(2), d))
        assertEquals("a note", FormDraft(values = mapOf("q3" to listOf(" a note "))).answer(fields[2]))
    }

    private fun inMessage(messageKey: String) = FormInMessage("t1", messageKey, form)

    @Test
    fun draftKeyNamesChatMessageAndForm() {
        assertEquals("chat:t1:m1|Answers to the memory check|q1,q2,q3", inMessage("m1").draftKey)
    }

    @Test
    fun activeFormNewestUnsent() {
        val forms = listOf(inMessage("m1"), inMessage("m2"))
        assertEquals(forms[1], activeForm(forms) { null })
        assertEquals(forms[1], activeForm(forms) { FormDraft() })
    }

    @Test
    fun activeFormSkipsSentNewest() {
        val forms = listOf(inMessage("m1"), inMessage("m2"))
        val sent = forms[1].draftKey
        assertEquals(forms[0], activeForm(forms) { if (it == sent) FormDraft(sent = true) else null })
    }

    @Test
    fun activeFormNoneWhenAllSent() {
        assertNull(activeForm(listOf(inMessage("m1"), inMessage("m2"))) { FormDraft(sent = true) })
        assertNull(activeForm(emptyList()) { null })
    }
}
