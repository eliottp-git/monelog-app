package com.monelog.app.sync

import com.monelog.app.data.Prefs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class SupabaseException(val code: Int, message: String) : Exception(message)

/** Minimal Supabase client: GoTrue email/password auth and PostgREST upsert/select. */
class SupabaseApi(private val http: OkHttpClient, private val prefs: Prefs) {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = true }
    private val jsonType = "application/json".toMediaType()

    val isConfigured get() = prefs.supabaseUrl.isNotBlank() && prefs.supabaseKey.isNotBlank()
    val isSignedIn get() = isConfigured && prefs.refreshToken != null && prefs.userId != null

    suspend fun signIn(email: String, password: String) = auth(
        "token?grant_type=password",
        buildJsonObject { put("email", email); put("password", password) },
    )

    /** Returns true when a session came back (email confirmation off), false when Supabase sent a confirmation email. */
    suspend fun signUp(email: String, password: String): Boolean {
        val res = authRaw("signup", buildJsonObject { put("email", email); put("password", password) })
        return if (res["access_token"] != null) { saveSession(res); true } else false
    }

    fun signOut() = prefs.clearSession()

    private suspend fun auth(path: String, body: JsonObject) = saveSession(authRaw(path, body))

    private fun authRaw(path: String, body: JsonObject): JsonObject {
        val req = Request.Builder()
            .url("${prefs.supabaseUrl}/auth/v1/$path")
            .header("apikey", prefs.supabaseKey)
            .post(body.toString().toRequestBody(jsonType))
            .build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) {
                val msg = runCatching {
                    val o = json.parseToJsonElement(text).jsonObject
                    (o["msg"] ?: o["error_description"] ?: o["message"] ?: o["error"])?.jsonPrimitive?.contentOrNull
                }.getOrNull() ?: text.take(200)
                throw SupabaseException(r.code, msg)
            }
            return json.parseToJsonElement(text).jsonObject
        }
    }

    private fun saveSession(o: JsonObject) {
        prefs.accessToken = o["access_token"]?.jsonPrimitive?.contentOrNull
        prefs.refreshToken = o["refresh_token"]?.jsonPrimitive?.contentOrNull
        val expiresIn = o["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600
        prefs.tokenExpiresAt = System.currentTimeMillis() + expiresIn * 1000
        o["user"]?.jsonObject?.let { u ->
            prefs.userId = u["id"]?.jsonPrimitive?.contentOrNull
            prefs.userEmail = u["email"]?.jsonPrimitive?.contentOrNull
        }
    }

    private suspend fun token(): String {
        if (System.currentTimeMillis() > prefs.tokenExpiresAt - 60_000) refresh()
        return prefs.accessToken ?: throw SupabaseException(401, "Not signed in")
    }

    private suspend fun refresh() {
        val rt = prefs.refreshToken ?: throw SupabaseException(401, "Not signed in")
        auth("token?grant_type=refresh_token", buildJsonObject { put("refresh_token", rt) })
    }

    /** Upserts rows by id. insertOnly leaves rows that already exist on the server untouched. */
    suspend fun upsert(table: String, bodyJson: String, insertOnly: Boolean) {
        val prefer = if (insertOnly) "resolution=ignore-duplicates,return=minimal" else "resolution=merge-duplicates,return=minimal"
        request {
            Request.Builder()
                .url("${prefs.supabaseUrl}/rest/v1/$table?on_conflict=id")
                .header("Prefer", prefer)
                .post(bodyJson.toRequestBody(jsonType))
        }
    }

    /** Rows changed on the server after [since], oldest first. */
    suspend fun changedSince(table: String, since: String, offset: Int, limit: Int): String {
        val url = "${prefs.supabaseUrl}/rest/v1/$table".toHttpUrl().newBuilder()
            .addQueryParameter("select", "*")
            .addQueryParameter("updated_at", "gt.$since")
            .addQueryParameter("order", "updated_at.asc,id.asc")
            .addQueryParameter("offset", offset.toString())
            .addQueryParameter("limit", limit.toString())
            .build()
        return request { Request.Builder().url(url).get() }
    }

    private suspend fun request(build: () -> Request.Builder): String {
        var attempt = 0
        while (true) {
            val req = build()
                .header("apikey", prefs.supabaseKey)
                .header("Authorization", "Bearer ${token()}")
                .build()
            http.newCall(req).execute().use { r ->
                val text = r.body?.string().orEmpty()
                if (r.isSuccessful) return text
                if (r.code == 401 && attempt == 0) { attempt++; prefs.tokenExpiresAt = 0; return@use }
                throw SupabaseException(r.code, text.take(300))
            }
        }
    }
}
