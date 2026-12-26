package sk.awantech.stem

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.EventLog
import java.io.IOException

class StorageFailureTest {
    @Test
    fun aFailedWriteIsNotedWithoutItsMessageAndTheScopeLivesOn() {
        val lines = mutableListOf<String>()
        val log = object : EventLog {
            override fun log(event: String, ids: Map<String, String>, numbers: Map<String, Long>) {
                lines.add("$event $ids $numbers")
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + storageFailureHandler(log))

        scope.launch { throw IOException("secret text") }

        assertEquals(listOf("storage.write_failed {} {}"), lines)
        assertTrue(scope.isActive)
    }
}
