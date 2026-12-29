package com.monelog.app.ui.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.monelog.app.Services
import com.monelog.app.assistant.AssistantSettings
import com.monelog.app.assistant.ChatException
import com.monelog.app.ui.settings.Section
import com.monelog.app.ui.theme.*
import kotlinx.coroutines.launch

/** Shortcuts that fill in the address and a low-cost model; any other provider that takes the same format can be typed in. */
private class Provider(val name: String, val address: String, val model: String = "")
private val providers = listOf(
    Provider("Z.ai (GLM)", "https://api.z.ai/api/paas/v4", "glm-5.3-flash"),
    Provider("Claude", "https://api.anthropic.com/v1", "claude-haiku-5-5"),
    Provider("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "gemini-3.8-flash"),
    Provider("OpenAI", "https://api.openai.com/v1", "gpt-6-luna"),
    Provider("DeepSeek", "https://api.deepseek.com", "deepseek-flash"),
    Provider("Mistral", "https://api.mistral.ai/v1", "mistral-small-latest"),
    Provider("Grok", "https://api.x.ai/v1", "grok-4.7"),
    Provider("Groq", "https://api.groq.com/openai/v1"),
    Provider("OpenRouter", "https://openrouter.ai/api/v1"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantSettingsScreen(services: Services, onBack: () -> Unit) {
    val settings = services.assistantSettings
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var address by remember { mutableStateOf(settings.address) }
    var model by remember { mutableStateOf(settings.model) }
    // Never filled in with the saved key, so it can't be read off the screen.
    var key by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(settings.hasKey) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val validAddress = AssistantSettings.parseAddress(address) != null
    // A saved key belongs to the provider it was entered for.
    val keepsKey = hasKey && settings.keepsKey(address)

    fun saveAndTest() {
        // Closes the keyboard, which would cover the result.
        focus.clearFocus()
        busy = true; result = null
        scope.launch {
            result = try {
                settings.save(address, model, key)
                hasKey = settings.hasKey; key = ""; address = settings.address; model = settings.model
                services.assistant.test()
                true to "It works. ${settings.model} answered."
            } catch (e: ChatException) {
                false to e.message!!
            } catch (e: java.security.GeneralSecurityException) {
                false to "This phone couldn't encrypt the key, so it was not saved."
            } finally { busy = false }
        }
    }

    Scaffold(
        containerColor = Bg,
        topBar = {
            TopAppBar(
                title = { Text("AI assistant", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Bg),
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("Provider") {
                Text("Works with any provider that accepts the OpenAI chat format and tools. Pick one, or choose Other and enter its address.", color = Muted, fontSize = 13.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val current = providers.find { it.address == AssistantSettings.tidyAddress(address) }
                    // A key typed for one provider must not go to the next.
                    fun choose(p: Provider?) { if (p != current) { address = p?.address.orEmpty(); model = p?.model.orEmpty(); key = ""; result = null } }
                    providers.forEach { p -> FilterChip(selected = p == current, onClick = { choose(p) }, label = { Text(p.name) }) }
                    FilterChip(selected = current == null, onClick = { choose(null) }, label = { Text("Other") })
                }
                OutlinedTextField(address, { address = it }, label = { Text("Address") }, placeholder = { Text("https://…") }, singleLine = true,
                    isError = address.isNotBlank() && !validAddress,
                    supportingText = if (address.isNotBlank() && !validAddress) ({ Text("Enter a web address that starts with https://") }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(model, { model = it }, label = { Text("Model") }, supportingText = { Text("The exact name from your provider's list of models") },
                    singleLine = true, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(key, { key = it }, label = { Text(if (keepsKey) "API key saved. Paste a new one to replace it" else "API key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = ::saveAndTest, enabled = !busy && validAddress && model.isNotBlank() && (key.isNotBlank() || keepsKey)) {
                        Text(if (busy) "Testing…" else "Save and test")
                    }
                    if (hasKey) TextButton(onClick = { settings.removeKey(); hasKey = false; result = null }, enabled = !busy) { Text("Remove key") }
                }
                result?.let { (ok, text) -> Text(text, color = if (ok) IncomeGreen else ExpenseRed, fontSize = 13.sp) }
            }
            Section("Privacy") {
                Text("Your key is encrypted on this phone and sent only to the address above.", color = Muted, fontSize = 13.sp)
                Text("When you ask something, the provider receives your question, and the names, notes, categories and amounts of the records needed to answer it. Your provider charges you for each question.",
                    color = Muted, fontSize = 13.sp)
            }
            Spacer(Modifier.navigationBarsPadding().height(24.dp))
        }
    }
}
