package sk.awantech.stem.core.wire

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

object StemJson {
    /** The one configuration for everything sent to or read from the server. */
    val json = Json {
        // A newer server may add fields, or send a value this build cannot read.
        ignoreUnknownKeys = true
        coerceInputValues = true
        // Unset optional fields are left out rather than sent as null or a default.
        explicitNulls = false
        encodeDefaults = false
    }
}

/** The value under [key], or null when this is not an object or the value is absent or null. */
fun JsonElement?.obj(key: String): JsonElement? =
    (this as? JsonObject)?.get(key)?.takeUnless { it is JsonNull }

/** The string under [key]; null for any other type. */
fun JsonElement?.str(key: String): String? =
    (obj(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

/** The whole number under [key]; null for any other type, including a quoted number. */
fun JsonElement?.int(key: String): Int? =
    (obj(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
