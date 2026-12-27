package sk.awantech.stem.core.send

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.Upload
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.int

class SendRecordTest {
    @Test fun versionOneRecordLoads() {
        val old = """{"version":1,"turnId":"t1","input":{"input":"hi","turnId":"t1"},""" +
            """"draftKey":"new","draftId":"d1","firstAttemptMs":1}"""
        val record = StemJson.json.decodeFromString(SendRecord.serializer(), old)
        assertEquals(emptyList<AttachedFile>(), record.entries)
        assertEquals(emptyMap<String, Upload>(), record.uploads)
        assertNull(record.postedAtMs)
    }

    @Test fun oldRecordRestoresOnRefuse() {
        val old = """{"version":2,"turnId":"t1","input":{"input":"hi","turnId":"t1"},""" +
            """"draftKey":"new","draftId":"d1","firstAttemptMs":1}"""
        assertTrue(StemJson.json.decodeFromString(SendRecord.serializer(), old).restoreOnRefuse)
        val component = SendRecord(
            turnId = "t1",
            input = StartTurnInput("Yes", "thread-1", "t1"),
            draftKey = "component:thread-1",
            draftId = "d1",
            firstAttemptMs = 1,
            restoreOnRefuse = false,
        )
        val json = StemJson.json.encodeToJsonElement(SendRecord.serializer(), component)
        assertEquals(2, json.int("version"))
        assertFalse(StemJson.json.decodeFromJsonElement(SendRecord.serializer(), json).restoreOnRefuse)
    }

    @Test fun newRecordWritesVersionTwo() {
        val record = SendRecord(
            turnId = "t1",
            input = StartTurnInput("hi", turnId = "t1"),
            draftKey = "new",
            draftId = "d1",
            firstAttemptMs = 1,
        )
        val json = StemJson.json.encodeToJsonElement(SendRecord.serializer(), record)
        assertEquals(2, json.int("version"))
    }

    @Test fun recordWithFilesRoundTrips() {
        val pages = listOf(
            AttachedFile("p1", "scan-1.jpg", "image/jpeg", 10),
            AttachedFile("p2", "scan-2.jpg", "image/jpeg", 12),
        )
        val record = SendRecord(
            turnId = "t1",
            input = StartTurnInput("look", turnId = "t1"),
            draftKey = "new",
            draftId = "d1",
            firstAttemptMs = 5,
            entries = listOf(AttachedFile("f1", "scan.pdf", "application/pdf", 40, pages)),
            uploads = mapOf("p1" to Upload("stem-upload:1", 3), "p2" to Upload("stem-upload:2", 4)),
            postedAtMs = 5,
        )
        val json = StemJson.json.encodeToString(SendRecord.serializer(), record)
        assertEquals(record, StemJson.json.decodeFromString(SendRecord.serializer(), json))
    }
}
