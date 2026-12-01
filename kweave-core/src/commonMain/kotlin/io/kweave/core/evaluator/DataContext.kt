package io.kweave.core.evaluator

import io.kweave.core.compiler.DataPath
import io.kweave.core.compiler.PathSegment
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Read-only client environment snapshot injected during hot-path evaluation.
 */
public data class KweaveEnv(
    val now: Long,
    val platform: String = "common",
    val darkMode: Boolean = false,
) {
    public fun toJsonObject(): JsonObject = JsonObject(
        mapOf(
            "now" to JsonPrimitive(now),
            "platform" to JsonPrimitive(platform),
            "darkMode" to JsonPrimitive(darkMode),
        )
    )
}

/**
 * Lightweight singly-linked local scope frame for `repeat` iterations (zero Map allocation per item).
 */
internal class LocalFrame(
    val parent: LocalFrame?,
    val alias: String,
    val item: JsonElement,
    val index: Int,
) {
    fun lookup(name: String): JsonElement? {
        var cursor: LocalFrame? = this
        while (cursor != null) {
            if (cursor.alias == name) return cursor.item
            if (name == "index") return JsonPrimitive(cursor.index)
            cursor = cursor.parent
        }
        return null
    }
}

/**
 * Immutable evaluation context holding root scopes: `data`, `user`, `env`, and optional repeat locals (`item`, `index`).
 * Optimized for Kotlin/Native hot paths: direct `env` field resolution (no lazy JsonObject) and linked [LocalFrame]s.
 */
public class DataContext private constructor(
    public val data: JsonElement,
    public val user: JsonElement,
    public val env: KweaveEnv,
    public val locals: Map<String, JsonElement>,
    private val frame: LocalFrame?,
) {
    public constructor(
        data: JsonElement = JsonObject(emptyMap()),
        user: JsonElement = JsonObject(emptyMap()),
        env: KweaveEnv = KweaveEnv(now = 0L),
        locals: Map<String, JsonElement> = emptyMap(),
    ) : this(data, user, env, locals, null)

    public fun withLocal(alias: String, item: JsonElement, index: Int): DataContext =
        DataContext(
            data = data,
            user = user,
            env = env,
            locals = locals,
            frame = LocalFrame(parent = frame, alias = alias, item = item, index = index),
        )

    public fun resolve(path: DataPath): JsonElement? {
        if (path.root == "env") {
            return resolveEnv(path.segments)
        }

        var current: JsonElement? = when (path.root) {
            "data" -> data
            "user" -> user
            else -> frame?.lookup(path.root) ?: locals[path.root]
        } ?: return null

        val segments = path.segments
        for (i in segments.indices) {
            current = when (val segment = segments[i]) {
                is PathSegment.Property -> resolveProperty(current, segment.name)
                is PathSegment.Index -> resolveIndex(current, segment.index)
            } ?: return null
        }
        return if (current is JsonNull) null else current
    }

    private fun resolveEnv(segments: List<PathSegment>): JsonElement? {
        if (segments.isEmpty()) return env.toJsonObject()
        val first = segments[0] as? PathSegment.Property ?: return null
        var current: JsonElement = when (first.name) {
            "now" -> JsonPrimitive(env.now)
            "platform" -> JsonPrimitive(env.platform)
            "darkMode" -> JsonPrimitive(env.darkMode)
            else -> return null
        }
        for (i in 1 until segments.size) {
            current = when (val segment = segments[i]) {
                is PathSegment.Property -> resolveProperty(current, segment.name)
                is PathSegment.Index -> resolveIndex(current, segment.index)
            } ?: return null
        }
        return current
    }

    private fun resolveProperty(current: JsonElement?, name: String): JsonElement? = when (current) {
        is JsonObject -> current[name]
        is JsonArray -> when (name) {
            "length" -> JsonPrimitive(current.size)
            "isEmpty" -> JsonPrimitive(current.isEmpty())
            else -> null
        }
        is JsonPrimitive -> if (current.isString) {
            when (name) {
                "length" -> JsonPrimitive(current.content.length)
                "isEmpty" -> JsonPrimitive(current.content.isEmpty())
                else -> null
            }
        } else {
            null
        }
        else -> null
    }

    private fun resolveIndex(current: JsonElement?, index: Int): JsonElement? = when (current) {
        is JsonArray -> if (index in 0 until current.size) current[index] else null
        else -> null
    }
}

internal fun JsonElement?.asDisplayString(): String = when (this) {
    null, is JsonNull -> ""
    is JsonPrimitive -> content
    else -> toString()
}

internal fun JsonElement?.asDoubleOrNull(): Double? = (this as? JsonPrimitive)?.doubleOrNull

internal fun JsonElement?.asLongOrNull(): Long? = (this as? JsonPrimitive)?.longOrNull

internal fun JsonElement?.asBooleanOrNull(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
