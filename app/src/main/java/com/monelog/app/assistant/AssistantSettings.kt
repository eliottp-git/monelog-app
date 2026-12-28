package com.monelog.app.assistant

import com.monelog.app.data.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Where questions go: any provider that accepts OpenAI's chat completions format. */
class Connection(val address: String, val model: String, val key: String)

/** The provider, model and key entered in Settings. The key is only ever saved encrypted. */
class AssistantSettings(private val prefs: Prefs, private val vault: KeyVault) {
    private val _ready = MutableStateFlow(isComplete())
    /** Everything needed to ask a question is filled in. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    val address: String get() = prefs.assistantAddress
    val model: String get() = prefs.assistantModel
    val hasKey: Boolean get() = prefs.assistantKey != null

    private fun isComplete() = address.isNotBlank() && model.isNotBlank() && hasKey

    /** The saved key is only ever sent to the provider it was entered for. */
    fun keepsKey(newAddress: String) = parseAddress(newAddress)?.host == parseAddress(address)?.host

    /** A blank [newKey] keeps the saved one, unless the address now belongs to another provider. */
    fun save(address: String, model: String, newKey: String) {
        // Encrypted first: if that fails, nothing changes.
        val key = if (newKey.isNotBlank()) vault.encrypt(newKey.trim()) else prefs.assistantKey.takeIf { keepsKey(address) }
        prefs.assistantAddress = tidyAddress(address)
        prefs.assistantModel = model.trim()
        prefs.assistantKey = key
        _ready.value = isComplete()
    }

    fun removeKey() {
        prefs.assistantKey = null
        _ready.value = false
    }

    /** Null when something is missing, or when the key can no longer be read. */
    fun connection(): Connection? {
        val key = prefs.assistantKey?.let(vault::decrypt)
        if (key == null && hasKey) removeKey()
        return if (key == null || !isComplete()) null else Connection(address, model, key)
    }

    companion object {
        /** People often paste the full request address from a provider's examples. */
        fun tidyAddress(text: String) = text.trim().trimEnd('/').removeSuffix("/chat/completions").trimEnd('/')

        /** Only https, as the key and the records travel in the request. */
        fun parseAddress(text: String): HttpUrl? = tidyAddress(text).toHttpUrlOrNull()?.takeIf { it.isHttps }
    }
}
