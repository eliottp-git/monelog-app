package com.monelog.app.data

import android.content.Context
import com.monelog.app.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("monelog", Context.MODE_PRIVATE).also { sp ->
        // One-time move from the app's working name, so existing installs keep their session.
        val old = context.getSharedPreferences("pocketplan", Context.MODE_PRIVATE)
        if (sp.all.isEmpty() && old.all.isNotEmpty()) {
            val e = sp.edit()
            old.all.forEach { (k, v) ->
                when (v) {
                    is String -> e.putString(k, v); is Boolean -> e.putBoolean(k, v)
                    is Long -> e.putLong(k, v); is Int -> e.putInt(k, v); is Float -> e.putFloat(k, v)
                }
            }
            e.commit(); old.edit().clear().commit()
        }
    }

    private val _mainCurrency = MutableStateFlow(sp.getString("main_currency", "USD")!!)
    val mainCurrency: StateFlow<String> = _mainCurrency.asStateFlow()
    fun setMainCurrency(code: String) {
        sp.edit().putString("main_currency", code).apply(); _mainCurrency.value = code
    }

    private val _shownCurrencies = MutableStateFlow(
        sp.getString("shown_currencies", "USD,GBP,EUR")!!.split(',').filter { it.isNotBlank() }
    )
    /** Currencies whose conversions are shown under each record. */
    val shownCurrencies: StateFlow<List<String>> = _shownCurrencies.asStateFlow()
    fun setShownCurrencies(codes: List<String>) {
        sp.edit().putString("shown_currencies", codes.joinToString(",")).apply(); _shownCurrencies.value = codes
    }

    var lastUsedCurrency: String?
        get() = sp.getString("last_currency", null)
        set(v) = sp.edit().putString("last_currency", v).apply()

    /** Starter categories not yet used, edited or settled by a first sync, so not yet sent to the cloud. */
    var pendingDefaultCategories: Set<String>
        get() = sp.getStringSet("pending_default_categories", emptySet())!!.toSet()
        set(v) = sp.edit().putStringSet("pending_default_categories", v).apply()

    var seedImported: Boolean
        get() = sp.getBoolean("seed_imported", false)
        set(v) = sp.edit().putBoolean("seed_imported", v).apply()

    var supabaseUrl: String
        get() = sp.getString("sb_url", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.SUPABASE_URL
        set(v) = sp.edit().putString("sb_url", v.trim().trimEnd('/')).apply()

    var supabaseKey: String
        get() = sp.getString("sb_key", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.SUPABASE_KEY
        set(v) = sp.edit().putString("sb_key", v.trim()).apply()

    var accessToken: String?
        get() = sp.getString("sb_access", null)
        set(v) = sp.edit().putString("sb_access", v).apply()
    var refreshToken: String?
        get() = sp.getString("sb_refresh", null)
        set(v) = sp.edit().putString("sb_refresh", v).apply()
    var tokenExpiresAt: Long
        get() = sp.getLong("sb_expires", 0)
        set(v) = sp.edit().putLong("sb_expires", v).apply()
    var userId: String?
        get() = sp.getString("sb_user", null)
        set(v) = sp.edit().putString("sb_user", v).apply()
    var userEmail: String?
        get() = sp.getString("sb_email", null)
        set(v) = sp.edit().putString("sb_email", v).apply()

    var assistantAddress: String
        get() = sp.getString("ai_address", "")!!
        set(v) = sp.edit().putString("ai_address", v).apply()
    var assistantModel: String
        get() = sp.getString("ai_model", "")!!
        set(v) = sp.edit().putString("ai_model", v).apply()
    /** The provider's API key, always encrypted; see AssistantSettings. */
    var assistantKey: String?
        get() = sp.getString("ai_key_encrypted", null)
        set(v) = sp.edit().putString("ai_key_encrypted", v).apply()

    /** Whether new records get a location: null until the user has answered the question. */
    private val _locationsOn = MutableStateFlow(if (sp.contains("locations_on")) sp.getBoolean("locations_on", false) else null)
    val locationsOn: StateFlow<Boolean?> = _locationsOn.asStateFlow()
    fun setLocationsOn(on: Boolean) {
        sp.edit().putBoolean("locations_on", on).remove("locations_ask_again").apply(); _locationsOn.value = on
    }

    /** When to bring the question up once more after a "Not Now"; null when there is no reminder to come. */
    val askAboutLocationsAgainAt: Long? get() = sp.getLong("locations_ask_again", 0).takeIf { it > 0 }

    /** The answer "Not Now". Only the first one is followed by a reminder, at [remindAt]. */
    fun declineLocations(remindAt: Long?) {
        setLocationsOn(false)
        if (remindAt != null) sp.edit().putLong("locations_ask_again", remindAt).apply()
    }

    /** The Supabase project has no table for locations yet, so they are only on this phone. */
    private val _locationTableMissing = MutableStateFlow(sp.getBoolean("location_table_missing", false))
    val locationTableMissing: StateFlow<Boolean> = _locationTableMissing.asStateFlow()
    fun setLocationTableMissing(missing: Boolean) {
        if (missing == _locationTableMissing.value) return
        sp.edit().putBoolean("location_table_missing", missing).apply(); _locationTableMissing.value = missing
    }

    fun lastPull(table: String): String = sp.getString("pull_$table", "1970-01-01T00:00:00Z")!!
    fun setLastPull(table: String, ts: String) = sp.edit().putString("pull_$table", ts).apply()

    private val _syncStatus = MutableStateFlow(sp.getString("sync_status", "Not synced yet")!!)
    val syncStatus: StateFlow<String> = _syncStatus.asStateFlow()
    fun setSyncStatus(s: String) {
        sp.edit().putString("sync_status", s).apply(); _syncStatus.value = s
    }

    fun clearSession() {
        sp.edit().remove("sb_access").remove("sb_refresh").remove("sb_expires").remove("sb_user")
            .remove("sb_email").remove("pull_transactions").remove("pull_categories").remove("pull_recurrences")
            .remove("pull_transaction_locations").apply()
    }
}
