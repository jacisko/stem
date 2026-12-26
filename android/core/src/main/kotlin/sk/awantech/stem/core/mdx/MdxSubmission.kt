package sk.awantech.stem.core.mdx

import kotlinx.serialization.Serializable

/**
 * A form's picks and typed answers, by field key. Every value is a list: one entry for a text
 * field or a single choice, any number for a multiple choice.
 */
@Serializable
data class FormDraft(
    val values: Map<String, List<String>> = emptyMap(),
    /** Text typed under "Other…", per field. */
    val others: Map<String, String> = emptyMap(),
    val sent: Boolean = false,
) {
    /** What the field would send; empty when it is not answered. */
    fun answer(field: ComponentSpec.FormField): String {
        val picked = values[field.key].orEmpty()
        if (field.kind != ComponentSpec.FieldKind.CHOICE) return picked.firstOrNull().orEmpty().trimBlank()
        return picked.map { if (it == OTHER) others[field.key].orEmpty().trimBlank() else it }
            .filter { it.isNotEmpty() }
            .joinToString(", ")
    }

    fun answered(fields: List<ComponentSpec.FormField>): Int = fields.count { answer(it).isNotEmpty() }

    companion object {
        /** The value that stands for the "Other…" choice. */
        const val OTHER = "__other"
    }
}

/** A form draft and the key it is kept under, as written to disk. */
@Serializable
data class SavedFormDraft(val key: String, val draft: FormDraft)

/**
 * The messages a quiz and a form send. The wording is the same on every device, because the
 * assistant and the memory check read it: it is never translated.
 */
object MdxSubmission {
    /** [picks] holds the chosen choice's text by question index; an unpicked question has none. */
    fun quizResult(topic: String?, questions: List<ComponentSpec.Question>, picks: Map<Int, String>): String {
        val wrong = questions.withIndex().mapNotNull { (i, q) ->
            val pick = picks[i]
            if (pick != null && isRight(pick, q.answer.orEmpty())) return@mapNotNull null
            val prompt = q.prompt ?: "Question ${i + 1}"
            val chosen = pick?.trimBlank() ?: "(no answer)"
            "- \"$prompt\" — I answered \"$chosen\" (correct: \"${q.answer.orEmpty()}\")."
        }
        val named = if (topic.isNullOrEmpty()) "" else "$topic "
        val head = "I took the ${named}quiz and scored ${questions.size - wrong.size}/${questions.size}."
        val body = if (wrong.isEmpty()) {
            "\nI got them all right — anything else worth knowing about ${topic ?: "this topic"}?"
        } else {
            "\nI got these wrong:\n${wrong.joinToString("\n")}\nPlease explain the ones I missed."
        }
        return head + body
    }

    /** The prompt, then a line per field. */
    fun formAnswers(prompt: String?, fields: List<ComponentSpec.FormField>, draft: FormDraft): String {
        val head = if (prompt.isNullOrEmpty()) "" else "$prompt\n"
        return head + fields.joinToString("\n") { "- ${it.label}: ${draft.answer(it).ifEmpty { "(skipped)" }}" }
    }

    /** What a form field's Ask puts in front of the composer's text. */
    fun askPrefix(label: String): String = "About “$label”: "

    fun isRight(pick: String, answer: String): Boolean = pick.trimBlank().lowercase() == answer.trimBlank().lowercase()
}

/** A form of a chat and where it stands: [messageKey] is the reply's turn id, or its id. */
data class FormInMessage(val threadId: String, val messageKey: String, val spec: ComponentSpec.Form) {
    /** The key its draft is kept under. */
    val draftKey: String get() = "chat:$threadId:$messageKey|${spec.key}"
}

/**
 * The form the answer bar is for: the last one of [messages] that has not been sent. They are given
 * in message order and, within a reply, in the order they were first shown. [draftOf] takes a
 * [FormInMessage.draftKey].
 */
fun activeForm(messages: List<FormInMessage>, draftOf: (String) -> FormDraft?): FormInMessage? =
    messages.lastOrNull { draftOf(it.draftKey)?.sent != true }
