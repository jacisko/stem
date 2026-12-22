package sk.awantech.stem.core.send

import org.junit.Assert.assertEquals
import org.junit.Test
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.int

class SendRecordTest {
    @Test fun versionIsWritten() {
        val record = SendRecord(
            turnId = "t1",
            input = StartTurnInput("hi", turnId = "t1"),
            draftKey = "new",
            draftId = "d1",
            firstAttemptMs = 1,
        )
        val json = StemJson.json.encodeToJsonElement(SendRecord.serializer(), record)
        assertEquals(1, json.int("version"))
    }
}
