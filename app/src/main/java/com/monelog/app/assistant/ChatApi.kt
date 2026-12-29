package com.monelog.app.assistant

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Something the person can be told, already in plain words. */
class ChatException(message: String) : Exception(message)

class ToolCall(val id: String, val name: String, val arguments: String)

/** [message] is what has to be sent back for the model to carry on from here. */
class ChatReply(val message: JsonObject, val text: String, val toolCalls: List<ToolCall>, val finishReason: String?, val tokens: Int)

/**
 * One request to a provider that accepts OpenAI's chat completions format. The provider keeps nothing
 * between requests, so each one carries the whole conversation and the list of tools.
 */
class ChatApi(http: OkHttpClient) {
    // Models that think before answering can stay silent for a while.
    private val http = http.newBuilder().readTimeout(180, TimeUnit.SECONDS).build()
    private val jsonType = "application/json".toMediaType()

    /** Models that only take tools when told not to think first, as address and model. */
    private val withoutThinking = java.util.Collections.synchronizedSet(HashSet<String>())

    suspend fun send(to: Connection, messages: List<JsonObject>, tools: JsonArray): ChatReply {
        val base = AssistantSettings.parseAddress(to.address)
            ?: throw ChatException("The provider address in Settings has to start with https://")
        val id = "$base ${to.model}"
        var (code, body) = post(to, base, messages, tools, noThinking = id in withoutThinking)
        // OpenAI's newer models refuse tools in this format unless thinking is off. No other provider
        // is sent this setting, as some refuse what they don't know.
        if (code == 400 && id !in withoutThinking && errorText(parse(body))?.contains("reasoning_effort") == true) {
            val again = post(to, base, messages, tools, noThinking = true)
            if (again.first in 200..299) withoutThinking += id
            code = again.first; body = again.second
        }
        val json = parse(body)
        if (code !in 200..299) throw ChatException(explain(code, errorText(json), base.host))
        return read(json) ?: throw ChatException(errorText(json) ?: "${base.host} sent an answer this app can't read. Check the address in Settings.")
    }

    private fun parse(body: String): JsonElement? = runCatching { Json.parseToJsonElement(body) }.getOrNull()

    private suspend fun post(to: Connection, base: HttpUrl, messages: List<JsonObject>, tools: JsonArray, noThinking: Boolean): Pair<Int, String> {
        val request = try {
            Request.Builder()
                .url(base.newBuilder().addPathSegments("chat/completions").build())
                .header("Authorization", "Bearer ${to.key}")
                .post(buildJsonObject {
                    put("model", to.model)
                    put("messages", JsonArray(messages))
                    if (tools.isNotEmpty()) put("tools", tools)
                    if (noThinking) put("reasoning_effort", "none")
                }.toString().toRequestBody(jsonType))
                .build()
        } catch (e: IllegalArgumentException) {
            // Not e.message: it would show the key.
            throw ChatException("The API key has characters that can't be sent. Copy it again in Settings.")
        }
        return try {
            http.newCall(request).await()
        } catch (e: SocketTimeoutException) {
            throw ChatException("${base.host} took too long to answer. Try again.")
        } catch (e: IOException) {
            throw ChatException("Couldn't reach ${base.host}. Check your internet connection and the address in Settings.")
        }
    }

    private fun explain(code: Int, detail: String?, host: String): String {
        val said = detail?.let { " $host says: $it" }.orEmpty()
        if (code == 400 && detail != null && ("reasoning_effort" in detail || "v1/responses" in detail))
            return "This model can't use this app's tools. Choose another model from the same provider.$said"
        return when (code) {
            401, 403 -> "The API key was not accepted.$said"
            404 -> "Nothing found at this address, or no such model. Check both in Settings.$said"
            429 -> "Too many requests, or no credit left with your provider.$said"
            in 500..599 -> "The provider has a problem right now. Try again in a moment.$said"
            else -> "The request was refused ($code).$said"
        }
    }

    private fun errorText(json: JsonElement?): String? {
        val root = ((json as? JsonArray)?.firstOrNull() ?: json) as? JsonObject ?: return null
        val e = root["error"]
        return (((e as? JsonObject)?.get("message") ?: e ?: root["message"] ?: root["detail"]) as? JsonPrimitive)?.contentOrNull?.take(300)
    }

    private fun read(json: JsonElement?): ChatReply? {
        val root = json as? JsonObject ?: return null
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val message = choice["message"] as? JsonObject ?: return null
        val calls = (message["tool_calls"] as? JsonArray).orEmpty().mapIndexedNotNull { i, c ->
            val o = c as? JsonObject ?: return@mapIndexedNotNull null
            val f = o["function"] as? JsonObject ?: return@mapIndexedNotNull null
            // The format says arguments are JSON as text, but some providers send the object itself.
            val args = f["arguments"].let { (it as? JsonPrimitive)?.contentOrNull ?: (it as? JsonObject)?.toString() ?: "{}" }
            val id = (o["id"] as? JsonPrimitive)?.contentOrNull?.ifBlank { null } ?: "call_$i"
            ToolCall(id, (f["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(), args) to
                JsonObject(o + mapOf("id" to JsonPrimitive(id), "function" to JsonObject(f + ("arguments" to JsonPrimitive(args)))))
        }
        val text = when (val c = message["content"]) {
            is JsonPrimitive -> c.contentOrNull.orEmpty()
            is JsonArray -> c.joinToString("") { ((it as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull.orEmpty() }
            else -> ""
        }
        val back = buildJsonObject {
            put("role", "assistant")
            put("content", text)
            if (calls.isNotEmpty()) put("tool_calls", JsonArray(calls.map { it.second }))
            // Models that think want their own notes back while they are still calling tools.
            THINKING.forEach { k -> message[k]?.takeIf { it !is JsonNull }?.let { put(k, it) } }
        }
        val tokens = ((root["usage"] as? JsonObject)?.get("total_tokens") as? JsonPrimitive)?.intOrNull ?: 0
        return ChatReply(back, text.trim(), calls.map { it.first }, (choice["finish_reason"] as? JsonPrimitive)?.contentOrNull, tokens)
    }

    /** Cancelling the coroutine also stops the request. */
    private suspend fun Call.await(): Pair<Int, String> = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                val r = runCatching { response.use { it.code to it.body?.string().orEmpty() } }
                if (cont.isActive) r.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
            }
        })
    }

    companion object {
        /** Names providers use for a model's own notes. */
        val THINKING = setOf("reasoning_content", "reasoning", "reasoning_details")
    }
}
