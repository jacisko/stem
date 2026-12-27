package sk.awantech.stem.core.compose

import kotlinx.serialization.Serializable
import sk.awantech.stem.core.wire.ModelSummary

/** The format a new chat starts in, "mdx" or "md", until another is picked. */
const val DEFAULT_CHAT_FORMAT = "mdx"

/** The model settings sent with one turn; null leaves a field to the server. */
data class TurnSettings(
    val model: String?,
    val effort: String?,
    val serviceTier: String?,
    val format: String? = null,
) {
    companion object {
        val NONE = TurnSettings(model = null, effort = null, serviceTier = null)
    }
}

/** What the user picked in the composer on this phone. */
@Serializable
data class ComposerChoices(
    val model: String? = null,
    val effort: String? = null,
    val fast: Boolean = false,
    val newChatFormat: String = DEFAULT_CHAT_FORMAT,
)

/** The saved model if the server lists it, else the one the list marks as default, else the first. */
fun currentModel(choices: ComposerChoices, models: List<ModelSummary>): ModelSummary? =
    models.firstOrNull { it.id == choices.model }
        ?: models.firstOrNull { it.isDefault }
        ?: models.firstOrNull()

fun turnSettings(
    choices: ComposerChoices,
    models: List<ModelSummary>,
    newChat: Boolean,
): TurnSettings {
    val model = currentModel(choices, models)
    return TurnSettings(
        model = model?.id,
        // With no model list yet there is nothing to check the effort against.
        effort = choices.effort?.takeIf { model == null || it in model.supportedEfforts },
        serviceTier = if (choices.fast && model?.hasFast == true) "priority" else null,
        // The server keeps each chat's format, so it is only sent to make one.
        format = choices.newChatFormat.takeIf { newChat },
    )
}
