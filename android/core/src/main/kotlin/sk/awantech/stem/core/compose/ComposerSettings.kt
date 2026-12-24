package sk.awantech.stem.core.compose

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import sk.awantech.stem.core.ComposerPrefsStore
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ModelSummary
import sk.awantech.stem.core.wire.ServerSettings

/**
 * The composer's controls: the server's models, what was picked on this phone, and the
 * web search switch, which is the server's own setting.
 *
 * [scope] must run on a single thread, and the functions here are called on it.
 */
class ComposerSettings(
    private val client: StemClient,
    private val prefs: ComposerPrefsStore,
    val serverSettings: StateFlow<ServerSettings?>,
    private val scope: CoroutineScope,
) {
    private val _models = MutableStateFlow(emptyList<ModelSummary>())
    val models: StateFlow<List<ModelSummary>> = _models.asStateFlow()

    private val _choices = MutableStateFlow(prefs.load() ?: ComposerChoices())
    val choices: StateFlow<ComposerChoices> = _choices.asStateFlow()

    /** The server's value as last heard, to return to when a change does not get through. */
    private var serverWebSearch = false
    private val _webSearch = MutableStateFlow(false)
    val webSearch: StateFlow<Boolean> = _webSearch.asStateFlow()

    init {
        // Undispatched, so that the value already loaded cannot overwrite a later tap.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            serverSettings.filterNotNull().collect { heardWebSearch(it.webSearch.main) }
        }
    }

    /** Call after the server's settings have been read: both the web switch and the default model come from them. */
    suspend fun refreshModels() {
        // The flow does not emit settings equal to the ones it holds, even if a change
        // made from here has since moved the switch.
        serverSettings.value?.let { heardWebSearch(it.webSearch.main) }
        val list = try {
            client.call(Channels.BACKEND_LIST_MODELS, emptyList(), ListSerializer(ModelSummary.serializer()))
        } catch (_: StemFailure) {
            return
        }
        _models.value = list
        val settings = serverSettings.value ?: return
        // Kept as the phone's own, so that a later change on the desktop does not move it.
        if (list.none { it.id == _choices.value.model }) {
            choose(_choices.value.copy(model = settings.defaults?.model))
        }
    }

    fun pickModel(id: String) {
        val model = _models.value.firstOrNull { it.id == id } ?: return
        val old = _choices.value
        choose(
            old.copy(
                model = id,
                effort = old.effort?.let { if (it in model.supportedEfforts) it else model.defaultEffort },
                fast = old.fast && model.hasFast,
            ),
        )
        scope.launch {
            try {
                client.run(Channels.SETTINGS_UPDATE_DEFAULTS, listOf(buildJsonObject { put("model", id) }))
            } catch (_: StemFailure) {
                // The phone sends its own model with every turn anyway.
            }
        }
    }

    fun setEffort(e: String?) = choose(_choices.value.copy(effort = e))

    fun setFast(on: Boolean) = choose(_choices.value.copy(fast = on))

    fun setNewChatFormat(format: String) = choose(_choices.value.copy(newChatFormat = format))

    fun setWebSearch(on: Boolean) {
        _webSearch.value = on
        scope.launch {
            try {
                val saved = client.call(
                    Channels.SETTINGS_UPDATE_WEB_SEARCH,
                    listOf(buildJsonObject { put("main", on) }),
                    ServerSettings.serializer(),
                )
                heardWebSearch(saved.webSearch.main)
            } catch (_: StemFailure) {
                _webSearch.value = serverWebSearch
            }
        }
    }

    fun turn(newChat: Boolean): TurnSettings =
        turnSettings(_choices.value, _models.value, serverSettings.value?.defaults?.model, newChat)

    private fun heardWebSearch(on: Boolean) {
        serverWebSearch = on
        _webSearch.value = on
    }

    private fun choose(choices: ComposerChoices) {
        _choices.value = choices
        prefs.save(choices)
    }
}
