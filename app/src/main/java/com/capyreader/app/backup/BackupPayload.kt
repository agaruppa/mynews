package com.capyreader.app.backup

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One stored preference, with the type it had in SharedPreferences. The type travels with the value
 * so an `Int` cannot come back as a `String` and a `Set<String>` keeps its shape.
 */
@Serializable
data class BackupValue(
    val type: String,
    val value: String = "",
    val items: List<String> = emptyList(),
) {
    companion object {
        const val STRING = "string"
        const val INT = "int"
        const val LONG = "long"
        const val FLOAT = "float"
        const val BOOLEAN = "boolean"
        const val STRING_SET = "string_set"
    }
}

/**
 * What a My News settings backup holds: every setting the app keeps in its preferences, plus the
 * secrets that live in the Android Keystore ([secrets], already decrypted — the container around
 * this JSON encrypts them again with the password).
 *
 * The article database, the cache, the logs and the account itself are not part of it.
 */
@Serializable
data class BackupPayload(
    @SerialName("format") val format: Int = FORMAT,
    @SerialName("app_version") val appVersion: String = "",
    @SerialName("created_at") val createdAt: String = "",
    val preferences: Map<String, BackupValue> = emptyMap(),
    val secrets: Map<String, String> = emptyMap(),
) {
    val settingsCount: Int
        get() = preferences.size

    val secretNames: List<String>
        get() = secrets.keys.sorted()

    companion object {
        const val FORMAT = 1
    }
}

/** Reads and writes the JSON inside the encrypted container. */
object BackupPayloadCodec {
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encode(payload: BackupPayload): String = json.encodeToString(BackupPayload.serializer(), payload)

    /**
     * Parses the JSON of a decrypted backup. Throws on anything that is not a My News payload; the
     * caller reports it as a damaged file rather than crashing.
     */
    fun decode(text: String): BackupPayload = json.decodeFromString(BackupPayload.serializer(), text)
}
