package io.kweave.core.contract

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Fault-tolerant serializer implementing the layered deserialization contract:
 * - Built-in primitives are decoded into their strongly typed models.
 * - Any other node type (or malformed primitive / non-object JSON item) degrades into [SemanticNode],
 *   preserving [KweaveNode.fallback] without throwing [kotlinx.serialization.SerializationException].
 */
public object KweaveNodeSerializer : KSerializer<KweaveNode> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("io.kweave.core.contract.KweaveNode")

    private val reservedMetaKeys: Set<String> = setOf("type", "visible", "action", "track", "fallback")
    private val knownPrimitiveTypes: Set<String> = setOf(
        ColumnNode.TYPE,
        RowNode.TYPE,
        StackNode.TYPE,
        ScrollRowNode.TYPE,
        CarouselNode.TYPE,
        GridNode.TYPE,
        ImageNode.TYPE,
        TextNode.TYPE,
        RichTextNode.TYPE,
        ButtonNode.TYPE,
        BadgeNode.TYPE,
        ProgressNode.TYPE,
        DividerNode.TYPE,
        SpacerNode.TYPE,
    )
    private val recognizedSlotPropNames: Set<String> = setOf(
        "content", "header", "footer", "leading", "trailing", "child", "body", "slot",
    )

    override fun deserialize(decoder: Decoder): KweaveNode {
        val jsonDecoder = decoder as? JsonDecoder
            ?: error("KweaveNodeSerializer only supports JSON decoding")
        val element = jsonDecoder.decodeJsonElement() as? JsonObject
            ?: return SemanticNode(type = "unknown", props = JsonObject(emptyMap()))
        val json = jsonDecoder.json
        val type = (element["type"] as? JsonPrimitive)?.contentOrNull ?: "unknown"

        return runCatching {
            when (type) {
                ColumnNode.TYPE -> json.decodeFromJsonElement(ColumnNode.serializer(), element)
                RowNode.TYPE -> json.decodeFromJsonElement(RowNode.serializer(), element)
                StackNode.TYPE -> json.decodeFromJsonElement(StackNode.serializer(), element)
                ScrollRowNode.TYPE -> json.decodeFromJsonElement(ScrollRowNode.serializer(), element)
                CarouselNode.TYPE -> json.decodeFromJsonElement(CarouselNode.serializer(), element)
                GridNode.TYPE -> json.decodeFromJsonElement(GridNode.serializer(), element)
                ImageNode.TYPE -> json.decodeFromJsonElement(ImageNode.serializer(), element)
                TextNode.TYPE -> json.decodeFromJsonElement(TextNode.serializer(), element)
                RichTextNode.TYPE -> json.decodeFromJsonElement(RichTextNode.serializer(), element)
                ButtonNode.TYPE -> json.decodeFromJsonElement(ButtonNode.serializer(), element)
                BadgeNode.TYPE -> json.decodeFromJsonElement(BadgeNode.serializer(), element)
                ProgressNode.TYPE -> json.decodeFromJsonElement(ProgressNode.serializer(), element)
                DividerNode.TYPE -> json.decodeFromJsonElement(DividerNode.serializer(), element)
                SpacerNode.TYPE -> json.decodeFromJsonElement(SpacerNode.serializer(), element)
                else -> decodeSemanticNode(type, element, json)
            }
        }.getOrElse {
            // Even if a known primitive has malformed required fields, preserve fallback via SemanticNode.
            decodeSemanticNode(type, element, json)
        }
    }

    private fun decodeSemanticNode(type: String, element: JsonObject, json: Json): SemanticNode {
        val visible = (element["visible"] as? JsonPrimitive)?.contentOrNull
        val action = element["action"]?.let {
            runCatching { json.decodeFromJsonElement(ActionSpec.serializer(), it) }.getOrNull()
        }
        val track = element["track"]?.let {
            runCatching { json.decodeFromJsonElement(TrackSpec.serializer(), it) }.getOrNull()
        }
        val fallback = element["fallback"]?.let {
            runCatching { json.decodeFromJsonElement(KweaveNodeSerializer, it) }.getOrNull()
        }
        val props = LinkedHashMap<String, JsonElement>()
        element.forEach { (k, v) -> if (k !in reservedMetaKeys) props[k] = v }
        val slots = LinkedHashMap<String, KweaveNode>()
        for ((k, v) in props) {
            if (v is JsonObject) {
                val nestedType = (v["type"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                val isSlotCandidate = !nestedType.isNullOrBlank() && (
                    nestedType in knownPrimitiveTypes ||
                        k in recognizedSlotPropNames ||
                        k.endsWith("Slot") ||
                        k.endsWith("Node")
                    )
                if (isSlotCandidate) {
                    runCatching { json.decodeFromJsonElement(KweaveNodeSerializer, v) }
                        .getOrNull()
                        ?.let { slots[k] = it }
                }
            }
        }
        // Extracted slots are dropped from props: carrying the same node JSON in both places
        // double-compiles it and leaks raw template JSON into evaluated business props.
        for (slotKey in slots.keys) {
            props.remove(slotKey)
        }
        return SemanticNode(
            type = type,
            props = JsonObject(props),
            slots = slots,
            visible = visible,
            action = action,
            track = track,
            fallback = fallback,
        )
    }

    override fun serialize(encoder: Encoder, value: KweaveNode) {
        val jsonEncoder = encoder as? JsonEncoder
            ?: error("KweaveNodeSerializer only supports JSON encoding")
        val json = jsonEncoder.json
        val element = when (value) {
            is ColumnNode -> json.encodeToJsonElement(ColumnNode.serializer(), value)
            is RowNode -> json.encodeToJsonElement(RowNode.serializer(), value)
            is StackNode -> json.encodeToJsonElement(StackNode.serializer(), value)
            is ScrollRowNode -> json.encodeToJsonElement(ScrollRowNode.serializer(), value)
            is CarouselNode -> json.encodeToJsonElement(CarouselNode.serializer(), value)
            is GridNode -> json.encodeToJsonElement(GridNode.serializer(), value)
            is ImageNode -> json.encodeToJsonElement(ImageNode.serializer(), value)
            is TextNode -> json.encodeToJsonElement(TextNode.serializer(), value)
            is RichTextNode -> json.encodeToJsonElement(RichTextNode.serializer(), value)
            is ButtonNode -> json.encodeToJsonElement(ButtonNode.serializer(), value)
            is BadgeNode -> json.encodeToJsonElement(BadgeNode.serializer(), value)
            is ProgressNode -> json.encodeToJsonElement(ProgressNode.serializer(), value)
            is DividerNode -> json.encodeToJsonElement(DividerNode.serializer(), value)
            is SpacerNode -> json.encodeToJsonElement(SpacerNode.serializer(), value)
            is SemanticNode -> {
                val map = LinkedHashMap<String, JsonElement>()
                map["type"] = JsonPrimitive(value.type)
                value.props.forEach { (k, v) -> if (k !in reservedMetaKeys) map[k] = v }
                value.slots.forEach { (k, slotNode) ->
                    if (k !in reservedMetaKeys && k !in map) {
                        map[k] = json.encodeToJsonElement(KweaveNodeSerializer, slotNode)
                    }
                }
                value.visible?.let { map["visible"] = JsonPrimitive(it) }
                value.action?.let { map["action"] = json.encodeToJsonElement(ActionSpec.serializer(), it) }
                value.track?.let { map["track"] = json.encodeToJsonElement(TrackSpec.serializer(), it) }
                value.fallback?.let { map["fallback"] = json.encodeToJsonElement(KweaveNodeSerializer, it) }
                JsonObject(map)
            }
        }
        jsonEncoder.encodeJsonElement(element)
    }
}
