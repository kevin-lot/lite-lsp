package me.kevinlot.lite.core

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import java.io.StringReader
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder

/** The addresses and the JSON that a project writes: a text that is wrong gives a failure, never an exception. */
object LiteText {
    /** [text] without its `%` escapes. `+` stays: it is a space only in a form. */
    // The JDK tells a wrong escape only with this type
    @Suppress("hardening:catch_only_exception")
    fun decode(text: String): Outcome<String, LiteFailure> {
        val plusKept = text.replace("+", "%2B")
        return try {
            Outcome.Ok(URLDecoder.decode(
                plusKept,
                Charsets.UTF_8,
            ))
        } catch (_: IllegalArgumentException) {
            Outcome.Err(LiteFailure.Decode(text))
        }
    }

    /**
     * The object at the start of [text], with the comments that a `tsconfig.json` holds: `parseString` refuses one
     * after the object.
     */
    fun json(text: String): Outcome<JsonObject, LiteFailure> {
        val reader = JsonReader(StringReader(text)).apply { strictness = Strictness.LENIENT }
        return try {
            when (val root = JsonParser.parseReader(reader)) {
                is JsonObject -> Outcome.Ok(root)
                else -> Outcome.Err(LiteFailure.ParseJson(
                    "another JSON value",
                ))
            }
        } catch (e: JsonParseException) {
            Outcome.Err(LiteFailure.ParseJson(e.toString()))
        }
    }

    fun uri(text: String): Outcome<URI, LiteFailure> {
        return try {
            Outcome.Ok(URI(text))
        } catch (_: URISyntaxException) {
            Outcome.Err(LiteFailure.ParseUri(text))
        }
    }
}
