package sk.awantech.stem.core.send

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import sk.awantech.stem.core.Clock
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.SendRecordStore
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.send.SendRecord.AskReason
import sk.awantech.stem.core.send.SendRecord.State
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.StartTurnResult
import sk.awantech.stem.core.wire.StemJson
import java.util.UUID

/** The format a chat started on the phone runs in, until MDX components can be shown. */
const val NEW_CHAT_FORMAT = "md"

/** What the screens see of one send. */
sealed interface SendStatus {
    val turnId: String
    val text: String
    val threadId: String?

    /**
     * The turn id this send first went out with, once it had to start again
     * under a new one; null while it still has its first id.
     */
    val replaces: String?

    data class Sending(
        override val turnId: String,
        override val text: String,
        override val threadId: String?,
        override val replaces: String? = null,
    ) : SendStatus

    /** The answer was lost; waiting for the server to say whether it has the turn. */
    data class Checking(
        override val turnId: String,
        override val text: String,
        override val threadId: String?,
        override val replaces: String? = null,
    ) : SendStatus

    data class AskUser(
        override val turnId: String,
        override val text: String,
        override val threadId: String?,
        val reason: AskReason,
        override val replaces: String? = null,
    ) : SendStatus

    data class Accepted(
        override val turnId: String,
        override val text: String,
        override val threadId: String?,
        val result: StartTurnResult,
        override val replaces: String? = null,
    ) : SendStatus

    data class Refused(
        override val turnId: String,
        override val text: String,
        override val threadId: String?,
        val problem: Problem,
        override val replaces: String? = null,
    ) : SendStatus
}

/**
 * Sends messages so that none is lost and none starts twice.
 *
 * A send is recorded before it leaves and stays recorded until the server is
 * seen to take or refuse it. When the answer is lost, the server is asked
 * whether it has the turn; only if it has not, and the server still remembers
 * the turn id, is the same id sent again, which the server then starts at
 * most once.
 *
 * [scope] must run on a single thread, and the functions here are called on it.
 */
class SendManager(
    private val client: StemClient,
    private val connection: Connection,
    private val records: SendRecordStore,
    private val drafts: DraftStore,
    private val clock: Clock,
    private val log: EventLog,
    private val scope: CoroutineScope,
    private val lookup: TurnLookup = TurnLookup(client),
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val newTurnId: () -> String = { UUID.randomUUID().toString().lowercase() },
    /** Asks for a reconnect: a healthy stream sends no new snapshot by itself. */
    private val requestFreshSnapshot: () -> Unit = {},
) {
    private val _sends = MutableStateFlow(emptyList<SendStatus>())
    val sends: StateFlow<List<SendStatus>> = _sends.asStateFlow()

    /** The coroutine working on each send, by turn id. */
    private val jobs = mutableMapOf<String, Job>()

    /** A send started again under a new turn id, by that id, to the id it first went out with. */
    private val firstIds = mutableMapOf<String, String>()

    /**
     * Settles what the last run left behind, then checks every open send. A send
     * that waits for the user is only shown.
     */
    fun start() {
        for (r in records.all()) {
            // The text went back to the field before the record was deleted: the field wins.
            if (drafts.load(r.draftKey)?.restoredFromTurnId == r.turnId) {
                records.delete(r.turnId)
            } else {
                // Only the draft the send came from; a newer one under the key stays.
                drafts.delete(r.draftKey, r.draftId)
            }
        }
        for (r in records.all()) {
            if (jobs[r.turnId] != null) continue
            when (r.state) {
                State.Sending -> {
                    publish(SendStatus.Checking(r.turnId, r.input.input, r.input.threadId))
                    // Any snapshot of this run is newer than the last request.
                    work(r.turnId) { Delivery(r).check(above = 0) }
                }
                State.AskUser -> publish(asking(r, r.input.threadId))
            }
        }
    }

    /** Returns the turn id; the outcome arrives through [sends]. */
    fun send(draftKey: String, draft: Draft, threadId: String?, folderId: String?, knownThreadIds: List<String>?): String {
        val turnId = newTurnId()
        val newChat = threadId == null
        val record = SendRecord(
            turnId = turnId,
            // Model and effort are left out so that the server uses its own; the
            // format counts only on the turn that makes the chat.
            input = StartTurnInput(draft.text, threadId, turnId, format = if (newChat) NEW_CHAT_FORMAT else null),
            draftKey = draftKey,
            draftId = draft.id,
            folderId = folderId.takeIf { newChat },
            firstAttemptMs = clock.nowMs(),
            knownThreadIds = knownThreadIds.takeIf { newChat },
            serverUrl = client.creds.serverUrl,
        )
        // Record first: if the app ends between the two writes, the record names the draft to delete.
        records.save(record)
        drafts.delete(draftKey, draft.id)
        note("send.start", record)
        work(turnId) { Delivery(record).deliver() }
        return turnId
    }

    /** Ends the checks and resends and interrupts the turn, should the server have it. */
    fun stop(turnId: String) {
        jobs.remove(turnId)?.cancel()
        scope.launch {
            try {
                client.run(Channels.BACKEND_INTERRUPT_TURN, listOf(JsonPrimitive(turnId)))
            } catch (_: StemFailure) {
                // The turn may never have started; there is nothing more to stop.
            }
        }
        val record = record(turnId) ?: return
        if (record.state == State.Sending) ask(record, AskReason.Stopped, statusThread(turnId) ?: record.input.threadId)
    }

    /** The user's choice to send a send that waits for them. */
    fun sendAgain(turnId: String) {
        val record = record(turnId) ?: return
        if (record.state != State.AskUser || jobs[turnId] != null) return
        work(turnId) { Delivery(record).again() }
    }

    /** Puts the text back into the field. */
    fun edit(turnId: String) {
        jobs.remove(turnId)?.cancel()
        val record = record(turnId) ?: return
        drafts.restore(record)
        records.delete(turnId)
        unpublish(turnId)
    }

    fun discard(turnId: String) {
        jobs.remove(turnId)?.cancel()
        records.delete(turnId)
        unpublish(turnId)
    }

    /** One send's way to its outcome, with what its checks have seen so far. */
    private inner class Delivery(var record: SendRecord) {
        /** The snapshot whose history this send has read: each snapshot allows one read. */
        private var historyReadAt = -1L

        /** The snapshot count when the last request went out. */
        private var postedAt = -1L

        /** How old the send was when this coroutine took it on, and the monotonic time then. */
        private var anchorAgeMs = 0L
        private var anchorElapsedMs = 0L

        init {
            anchor()
        }

        private val text get() = record.input.input

        /** Never counts the send younger than the latest wall time already read for it. */
        private fun anchor() {
            val latest = maxOf(clock.nowMs(), record.lastSeenMs ?: record.firstAttemptMs)
            anchorAgeMs = latest - record.firstAttemptMs
            anchorElapsedMs = clock.elapsedMs()
        }

        /**
         * True once the server may have forgotten the turn id. A wall clock that
         * went back below a reading already taken can't be trusted, so that counts
         * as too old. Within one process the monotonic time also counts, which
         * catches a clock set back between two readings.
         */
        private fun tooOld(): Boolean {
            val now = clock.nowMs()
            val lastSeen = record.lastSeenMs
            if (now < record.firstAttemptMs || (lastSeen != null && now < lastSeen)) return true
            if (lastSeen == null || now > lastSeen) {
                // Kept with the record, so that a clock set back while the app is not running is noticed too.
                record = record.copy(lastSeenMs = now)
                records.save(record)
            }
            val age = maxOf(now - record.firstAttemptMs, anchorAgeMs + (clock.elapsedMs() - anchorElapsedMs))
            return age >= RESEND_WINDOW_MS
        }

        suspend fun deliver() {
            val unknown = post() ?: return
            if (connection.snapshots.value <= unknown.above) requestFreshSnapshot()
            check(unknown.above)
        }

        /**
         * Waits for a snapshot newer than [above], so that the running turns are
         * up to date, then finds the turn or sends it again.
         */
        suspend fun check(above: Long) {
            while (true) {
                publish(SendStatus.Checking(record.turnId, text, record.input.threadId))
                var count = awaitLive(above)
                if (count == postedAt) {
                    // No reconnect since the last try: the stream keeps the running turns current.
                    pause(RESEND_SPACING_MS)
                    count = awaitLive(above)
                }
                val found = find(count)
                if (found != Lookup.NotFound) return settle(found)
                // Past the window the server may have forgotten the id and would run it again.
                if (tooOld()) {
                    ask(record, AskReason.TooOld, record.input.threadId)
                    return
                }
                note("send.resend", record)
                post() ?: return
            }
        }

        /** The user asked to send again: look once more, then send. */
        suspend fun again() {
            publish(SendStatus.Checking(record.turnId, text, record.input.threadId))
            val count = awaitLive(0)
            val found = try {
                lookup.find(record.turnId, record.input.threadId, record.knownThreadIds, connection.liveTurns.value, true)
            } catch (_: StemFailure) {
                note("send.lookup", record, extra = mapOf("result" to "failed"))
                publish(asking(record, record.input.threadId))
                return
            }
            historyReadAt = count
            noteLookup(found)
            when (found) {
                is Lookup.Running, is Lookup.Replied -> settle(found)
                is Lookup.ReceivedNoReply -> {
                    // The server would answer the old id with the old, unfinished turn.
                    val id = newTurnId()
                    val fresh = record.copy(
                        turnId = id,
                        input = record.input.copy(turnId = id, threadId = found.threadId, format = null),
                        knownThreadIds = null,
                        firstAttemptMs = clock.nowMs(),
                        state = State.Sending,
                        reason = null,
                        lastSeenMs = null,
                    )
                    records.save(fresh)
                    records.delete(record.turnId)
                    firstIds[id] = firstIds.remove(record.turnId) ?: record.turnId
                    // In place, so that no list shows the send gone between its two ids.
                    replace(record.turnId, SendStatus.Sending(id, text, found.threadId))
                    note("send.start", fresh)
                    work(id) { Delivery(fresh).deliver() }
                }
                Lookup.NotFound -> {
                    // A window of its own, so that a resend that also gets no answer is checked again.
                    record = record.copy(
                        firstAttemptMs = clock.nowMs(),
                        state = State.Sending,
                        reason = null,
                        lastSeenMs = null,
                    )
                    records.save(record)
                    anchor()
                    note("send.resend", record)
                    deliver()
                }
            }
        }

        /** Sends the request; null once the send is settled, else how to wait for the check. */
        private suspend fun post(): Outcome.Unknown? {
            publish(SendStatus.Sending(record.turnId, text, record.input.threadId))
            postedAt = connection.snapshots.value
            when (val outcome = attempt()) {
                is Outcome.Answered -> accept(outcome.result)
                is Outcome.Found -> settle(outcome.lookup)
                is Outcome.Failed -> refuse(outcome.problem)
                is Outcome.Unknown -> {
                    note("send.unknown", record)
                    return outcome
                }
            }
            return null
        }

        /**
         * One request. A reconnect while it is open looks for the turn: if it runs
         * or has its answer, the request is dropped; otherwise it is dropped a
         * little later, since an answer that long overdue is not coming.
         */
        private suspend fun attempt(): Outcome = coroutineScope {
            val before = connection.snapshots.value
            val outcome = CompletableDeferred<Outcome>()
            val request = launch { outcome.complete(request()) }
            val watch = launch {
                val found = find(awaitLive(before))
                // The server writes the prompt to history before it marks the turn as
                // running, so a turn without an answer may still be starting here.
                if (found is Lookup.Running || found is Lookup.Replied) {
                    outcome.complete(Outcome.Found(found))
                } else {
                    pause(HANG_DROP_MS)
                    outcome.complete(Outcome.Unknown(above = before))
                }
            }
            val result = outcome.await()
            request.cancel()
            watch.cancel()
            result
        }

        private suspend fun request(): Outcome = try {
            val input = StemJson.json.encodeToJsonElement(StartTurnInput.serializer(), record.input)
            val result = client.call(Channels.BACKEND_START_TURN, listOf(input), StartTurnResult.serializer())
            connection.noteReachable()
            Outcome.Answered(result)
        } catch (e: StemFailure.Refused) {
            connection.noteReachable()
            Outcome.Failed(e.problem)
        } catch (e: StemFailure.Unauthorized) {
            Outcome.Failed(e.problem)
        } catch (_: StemFailure.Unknown) {
            Outcome.Unknown(above = connection.snapshots.value)
        }

        /** History is read only on a snapshot this send has not read it on. A failed read finds nothing. */
        private suspend fun find(count: Long): Lookup {
            val readHistory = count != historyReadAt
            val found = try {
                lookup.find(
                    record.turnId,
                    record.input.threadId,
                    record.knownThreadIds,
                    connection.liveTurns.value,
                    readHistory,
                )
            } catch (_: StemFailure) {
                note("send.lookup", record, extra = mapOf("result" to "failed"))
                return Lookup.NotFound
            }
            if (readHistory) historyReadAt = count
            noteLookup(found)
            return found
        }

        private fun noteLookup(found: Lookup) {
            val (result, thread) = when (found) {
                is Lookup.Running -> "running" to found.threadId
                is Lookup.Replied -> "replied" to found.threadId
                is Lookup.ReceivedNoReply -> "receivedNoReply" to found.threadId
                Lookup.NotFound -> "notFound" to record.input.threadId
            }
            note("send.lookup", record, thread, mapOf("result" to result))
        }

        private fun settle(found: Lookup) {
            when (found) {
                is Lookup.Running -> accept(StartTurnResult(found.threadId, record.turnId))
                is Lookup.Replied -> accept(StartTurnResult(found.threadId, record.turnId))
                is Lookup.ReceivedNoReply -> ask(record, AskReason.Interrupted, found.threadId)
                Lookup.NotFound -> error("nothing to settle")
            }
        }

        private fun accept(result: StartTurnResult) {
            val thread = result.threadId ?: record.input.threadId
            records.delete(record.turnId)
            publish(SendStatus.Accepted(record.turnId, text, thread, result))
            note("send.accepted", record, thread)
            val folder = record.folderId
            if (folder != null && thread != null) {
                // Outside this send's coroutine, which ends here.
                scope.launch {
                    try {
                        client.run(Channels.CHATS_SET_FOLDER, listOf(JsonPrimitive(thread), JsonPrimitive(folder)))
                    } catch (_: StemFailure) {
                        // The chat exists; it stays at the top level.
                    }
                }
            }
        }

        private fun refuse(problem: Problem) {
            // Draft first: if the app ends between the two writes, the marked draft wins.
            drafts.restore(record)
            records.delete(record.turnId)
            publish(SendStatus.Refused(record.turnId, text, record.input.threadId, problem))
            note("send.refused", record)
        }
    }

    private sealed interface Outcome {
        data class Answered(val result: StartTurnResult) : Outcome

        data class Found(val lookup: Lookup) : Outcome

        data class Failed(val problem: Problem) : Outcome

        /** The check waits for a snapshot newer than [above]. */
        data class Unknown(val above: Long) : Outcome
    }

    /** The newest snapshot count, once it is above [above] and the stream is live. */
    private suspend fun awaitLive(above: Long): Long =
        combine(connection.snapshots, connection.status) { count, status ->
            count.takeIf { status == ConnectionStatus.Live && it > above }
        }.filterNotNull().first()

    private fun ask(record: SendRecord, reason: AskReason, threadId: String?) {
        val asked = record.copy(state = State.AskUser, reason = reason)
        records.save(asked)
        publish(asking(asked, threadId))
        note("send.ask", asked, threadId, mapOf("reason" to reason.name))
    }

    private fun asking(r: SendRecord, threadId: String?) =
        SendStatus.AskUser(r.turnId, r.input.input, threadId, r.reason ?: AskReason.Interrupted)

    private fun record(turnId: String): SendRecord? = records.all().firstOrNull { it.turnId == turnId }

    private fun statusThread(turnId: String): String? = _sends.value.firstOrNull { it.turnId == turnId }?.threadId

    private fun publish(status: SendStatus) = replace(status.turnId, status)

    /** Puts [status] where the send under [turnId] is listed, or at the end. */
    private fun replace(turnId: String, status: SendStatus) {
        val named = named(status)
        val list = _sends.value
        val i = list.indexOfFirst { it.turnId == turnId }
        _sends.value = if (i < 0) list + named else list.toMutableList().also { it[i] = named }
    }

    private fun named(status: SendStatus): SendStatus {
        val first = firstIds[status.turnId] ?: return status
        return when (status) {
            is SendStatus.Sending -> status.copy(replaces = first)
            is SendStatus.Checking -> status.copy(replaces = first)
            is SendStatus.AskUser -> status.copy(replaces = first)
            is SendStatus.Accepted -> status.copy(replaces = first)
            is SendStatus.Refused -> status.copy(replaces = first)
        }
    }

    private fun unpublish(turnId: String) {
        firstIds.remove(turnId)
        _sends.value = _sends.value.filterNot { it.turnId == turnId }
    }

    /** Each send in its own coroutine, so that one that waits or fails holds up no other. */
    private fun work(turnId: String, block: suspend () -> Unit) {
        jobs.remove(turnId)?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) { block() }
        jobs[turnId] = job
        job.invokeOnCompletion { if (jobs[turnId] === job) jobs.remove(turnId) }
        job.start()
    }

    /** Ids only: the text never reaches the log. */
    private fun note(
        event: String,
        record: SendRecord,
        threadId: String? = record.input.threadId,
        extra: Map<String, String> = emptyMap(),
    ) {
        val ids = buildMap {
            put("turnId", record.turnId)
            threadId?.let { put("threadId", it) }
            putAll(extra)
        }
        log.log(event, ids)
    }

    private companion object {
        /** The server forgets a turn id after 10 minutes; this leaves a margin. */
        const val RESEND_WINDOW_MS = 540_000L
        const val RESEND_SPACING_MS = 5_000L
        const val HANG_DROP_MS = 10_000L
    }
}
