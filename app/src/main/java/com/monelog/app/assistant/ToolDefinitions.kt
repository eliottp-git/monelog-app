package com.monelog.app.assistant

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** What a model is told about one tool: its name, what it is for, and the inputs it takes (JSON Schema). */
class ToolDefinition(val name: String, val title: String, val description: String, val inputSchema: JsonObject) {
    val inputs: Set<String> get() = inputSchema.getValue("properties").jsonObject.keys
}

/**
 * The tools, read from assets/assistant-tools.json. They are data and not code so that another program
 * can offer the same ones. In the file, "inputs" at the top describes the inputs that several tools
 * share; a tool names the ones it takes and adds or replaces some in "own". Tools marked "app_only"
 * put something on this app's screen, so they are of no use to another program.
 */
object ToolDefinitions {
    const val FILE = "assistant-tools.json"

    fun parse(text: String): List<ToolDefinition> {
        val root = Json.parseToJsonElement(text).jsonObject
        val shared = root.getValue("inputs").jsonObject
        return root.getValue("tools").jsonArray.map { t ->
            val o = t.jsonObject
            fun text(key: String) = o.getValue(key).jsonPrimitive.content
            val properties = o.getValue("inputs").jsonArray.map { it.jsonPrimitive.content }.associateWith { shared.getValue(it) } +
                o["own"]?.jsonObject.orEmpty()
            ToolDefinition(text("name"), text("title"), text("description"), buildJsonObject {
                put("type", "object")
                put("properties", JsonObject(properties))
                put("required", o["required"] ?: JsonArray(emptyList()))
                put("additionalProperties", false)
            })
        }
    }

    /** The form that OpenAI-compatible providers expect. */
    fun toOpenAi(tools: List<ToolDefinition>): JsonArray = buildJsonArray {
        tools.forEach { t ->
            add(buildJsonObject {
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", t.name)
                    put("description", t.description)
                    put("parameters", t.inputSchema)
                })
            })
        }
    }
}
