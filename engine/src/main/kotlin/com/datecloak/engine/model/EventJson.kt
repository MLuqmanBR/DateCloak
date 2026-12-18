package com.datecloak.engine.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Single source of truth for all JSON that crosses Binder or is persisted. */
object EventJson {
    val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    inline fun <reified T> encode(value: T): String = json.encodeToString(value)

    inline fun <reified T> decode(text: String): T = json.decodeFromString(text)
}
