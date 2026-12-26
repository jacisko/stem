package sk.awantech.stem.storage

import sk.awantech.stem.core.ChatListCache
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.StemJson
import java.io.File

/** One file per paired device in [dir]. */
class FileChatListCache(private val dir: File, private val log: EventLog? = null) : ChatListCache {
    override fun load(deviceId: String): ChatListResult? = AtomicFiles.read(
        file(deviceId),
        { StemJson.json.decodeFromString(ChatListResult.serializer(), it.decodeToString()) },
        log,
    )

    override fun save(deviceId: String, r: ChatListResult) {
        AtomicFiles.write(file(deviceId), StemJson.json.encodeToString(ChatListResult.serializer(), r).encodeToByteArray())
    }

    override fun clear() {
        dir.deleteRecursively()
    }

    private fun file(deviceId: String) = File(dir, "$deviceId.json")
}
