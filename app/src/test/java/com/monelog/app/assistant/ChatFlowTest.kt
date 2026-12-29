package com.monelog.app.assistant

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.work.testing.WorkManagerTestInitHelper
import com.monelog.app.MainActivity
import com.monelog.app.MonelogApp
import com.monelog.app.Services
import com.monelog.app.data.CategoryEntity
import com.monelog.app.data.FxRateEntity
import com.monelog.app.data.TransactionEntity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** From setting up a provider to an answer worked out from the phone's records, in the real app with a scripted model. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ChatTestApp::class, qualifiers = "w411dp-h891dp-420dpi")
class ChatFlowTest {
    @get:Rule val ui = createEmptyComposeRule()
    private lateinit var activity: ActivityScenario<MainActivity>
    private val app get() = RuntimeEnvironment.getApplication() as ChatTestApp
    private val model get() = app.model

    @Before fun setUp() = runBlocking {
        app.start()
        val s = app.services
        s.prefs.setMainCurrency("THB")
        s.prefs.setShownCurrencies(emptyList())
        s.db.categories().upsert(listOf(CategoryEntity(id = "food", name = "Food", icon = "food", color = 0xFF4494F1.toInt(), isIncome = false, position = 0)))
        s.db.transactions().upsert(listOf(320.0, 180.0).mapIndexed { i, p ->
            TransactionEntity(id = "t$i", name = "Dinner $i", price = p, currency = "THB", categoryId = "food",
                from = LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), completed = true)
        })
        s.db.fx().upsert(FxRateEntity(LocalDate.now().toString(), """{"usd":1,"eur":0.8,"gbp":0.7,"thb":32}"""))
        s.fx.loadCache()
        activity = ActivityScenario.launch(MainActivity::class.java)
        Unit
    }

    @After fun tearDown() = activity.close()

    private fun waitFor(text: String) = ui.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)

    /** Saves what is on screen when the `shots` property names a folder. */
    private fun shot(name: String) {
        val dir = System.getProperty("shots").orEmpty().ifEmpty { return }
        ui.waitForIdle()
        activity.onActivity {
            val v = WindowInspector.getGlobalWindowViews().last()
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            v.draw(Canvas(b))
            File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun answer(text: String) = """{"choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"$text"}}],"usage":{"total_tokens":1500}}"""
    private fun call(tool: String, args: String) =
        """{"choices":[{"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"reasoning_content":"notes","tool_calls":[{"id":"c1","type":"function","function":{"name":"$tool","arguments":$args}}]}}],"usage":{"total_tokens":1000}}"""

    private fun signedUp() = app.services.assistantSettings.save("https://ai.example/v1", "glm-test", "secret-key")
    private fun type(q: String) { ui.onNodeWithContentDescription("Your question").performTextInput(q); ui.onNodeWithContentDescription("Send").performClick() }

    @Test fun setUpAskAndFollowUp() {
        waitFor("Dinner 0")
        shot("chat-feed")
        ui.onNodeWithContentDescription("Ask AI").performClick()
        waitFor("Ask questions about your records")
        ui.onNodeWithText("Set up").performClick()
        ui.onNodeWithText("Save and test").assertIsNotEnabled()
        ui.onNodeWithText("Z.ai (GLM)").performClick()
        ui.onNodeWithText("API key").performTextInput("secret-key")
        model.replies += answer("OK")
        ui.onNodeWithText("Save and test").performClick()
        waitFor("It works. glm-5.3-flash answered.")
        // The keyboard would cover the result if the field kept the focus.
        ui.onAllNodes(isFocused() and hasSetTextAction()).assertCountEquals(0)
        shot("chat-settings")
        assertEquals("https://api.z.ai/api/paas/v4/chat/completions", model.requests.last().first)
        assertEquals("Bearer secret-key", model.keys.last())
        // What is saved is not the key itself.
        val file = app.getSharedPreferences("monelog", 0).all.values.joinToString()
        assertFalse(file, "secret-key" in file)

        ui.onNodeWithContentDescription("Back").performClick()
        waitFor("What would you like to know?")
        shot("chat-welcome")
        // Arguments as text, as the format says.
        model.replies += call("get_totals", """"{\"type\":\"expense\",\"categories\":[\"Food\"]}"""" )
        model.replies += answer("You spent **฿500.00** on food:\\n- Dinner 0: ฿320.00\\n- Dinner 1: ฿180.00")
        type("How much on food?")
        waitFor("You spent ฿500.00 on food")
        ui.onNodeWithText("Based on: totals").performClick()
        waitFor("2 requests, 2,500 tokens")
        shot("chat-answer")

        val sent = model.requests.last().second.getValue("messages").jsonArray.map { it.jsonObject }
        assertEquals(listOf("system", "user", "assistant", "tool"), sent.map { it.getValue("role").jsonPrimitive.content })
        assertEquals("notes", sent[2].getValue("reasoning_content").jsonPrimitive.content)
        assertEquals("c1", sent[3].getValue("tool_call_id").jsonPrimitive.content)
        assertEquals("500.00", Json.parseToJsonElement(sent[3].getValue("content").jsonPrimitive.content).jsonObject.getValue("expenses").jsonPrimitive.content)

        // A follow-up carries the conversation, without the model's old notes. This provider sends arguments as an object.
        model.replies += call("get_top_records", """{"limit":1}""")
        model.replies += answer("Dinner 0.")
        type("And the biggest?")
        waitFor("Based on: biggest records")
        val next = model.requests.last().second.getValue("messages").jsonArray.map { it.jsonObject }
        assertEquals(listOf("system", "user", "assistant", "tool", "assistant", "user", "assistant", "tool"), next.map { it.getValue("role").jsonPrimitive.content })
        assertNull(next[2]["reasoning_content"])
        assertTrue("\"limit\":1" in next[6].getValue("tool_calls").jsonArray[0].jsonObject.getValue("function").jsonObject.getValue("arguments").jsonPrimitive.content)
        ui.onNodeWithContentDescription("Clear chat").performClick()
        waitFor("What would you like to know?")
    }

    @Test fun listsChartsAndAnalytics() {
        signedUp()
        app.services.prefs.setShownCurrencies(listOf("USD", "GBP", "EUR", "THB"))
        val month = YearMonth.now()
        fun at(d: LocalDate) = d.atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        runBlocking {
            app.services.db.categories().upsert(listOf("Travel" to 0xFFF76B15, "Home" to 0xFF12A594).mapIndexed { i, (n, c) ->
                CategoryEntity(id = n, name = n, icon = "food", color = c.toInt(), isIncome = false, position = i + 1) })
            app.services.db.transactions().upsert((1L..11L).flatMap { back ->
                listOf("food", "Travel", "Home").mapIndexed { i, c ->
                    TransactionEntity(id = "$c$back", name = if (c == "food") "711 Silom" else "$c item", description = if (i == 1) "snacks at 711" else null,
                        price = 400.0 + (back * 577 + i * 901) % 1500, currency = "THB", categoryId = c, from = at(month.minusMonths(back).atDay(5 + i)), completed = true)
                }
            })
        }
        waitFor("Dinner 0")
        ui.onNodeWithContentDescription("Ask AI").performClick()
        waitFor("What would you like to know?")

        model.replies += call("show_records", """{"title":"Records with 711","text":["711"]}""")
        model.replies += answer("There are **22 records** with 711 in the name or note.")
        type("List everything with 711")
        waitFor("22 Records")
        // Baht first, then the other chosen currencies, for each record and for the total.
        waitFor("-฿25,875.00")
        waitFor("-\$808.59  ·  -£566.02  ·  -€646.88")
        waitFor("\$58.69  £41.08  €46.95")
        shot("chat-list")
        // The list scrolls inside its card, and a record opens.
        ui.onNodeWithContentDescription("Records with 711").performScrollToIndex(21)
        ui.onAllNodesWithText("711 Silom").onFirst().performClick()
        ui.waitUntilDoesNotExist(hasText("22 Records"), 10_000)
        activity.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("22 Records")

        val from = month.minusMonths(11).atDay(1)
        model.replies += call("show_chart", """{"title":"Spending per month","from":"$from","group_by":"month"}""")
        model.replies += answer("Your spending went up and down.")
        type("Spending over the last 12 months?")
        waitFor("Your spending went up and down.")
        waitFor("average ")
        shot("chat-bars")
        model.replies += call("show_chart", """{"title":"By category","from":"$from","group_by":"month","split_by_category":true}""")
        model.replies += call("show_analytics_button", """{"from":"$from","to":"${LocalDate.now()}"}""")
        model.replies += answer("Travel moved the most.")
        type("And by category?")
        waitFor("Travel moved the most.")
        waitFor("Home")
        shot("chat-lines")
        // The chart has its own button, so the second one is left out.
        ui.onAllNodesWithText("Open in Analytics").onLast().performScrollTo().performClick()
        waitFor("All Categories")
        // In December the last 12 months are the calendar year.
        ui.onNodeWithText(if (month.monthValue == 12) "Year" else "12 Months").assertIsSelected()
        shot("chat-analytics")
    }

    @Test fun figuresInAnotherCurrencyAreNotCarriedOver() {
        signedUp()
        val a = app.services.assistant
        fun ask(q: String) { a.ask(q); ui.waitUntil(10_000) { a.turns.value.last().answer != null } }
        model.replies += answer("One."); ask("First")
        model.replies += answer("Two."); ask("Second")
        assertEquals(4, model.requests.last().second.getValue("messages").jsonArray.size)
        app.services.prefs.setMainCurrency("USD")
        model.replies += answer("Three."); ask("Third")
        val sent = model.requests.last().second.getValue("messages").jsonArray
        assertEquals(2, sent.size)
        assertTrue("Always answer in USD, written like \$1,234.50" in sent[0].jsonObject.getValue("content").jsonPrimitive.content)
    }

    @Test fun aRefusalIsExplainedAndCanBeTriedAgain() {
        signedUp()
        waitFor("Dinner 0")
        ui.onNodeWithContentDescription("Ask AI").performClick()
        waitFor("What would you like to know?")
        model.replies += """429:{"error":{"code":"1113","message":"Insufficient balance or no resource package. Please recharge."}}"""
        type("Hello")
        waitFor("no credit left")
        waitFor("Please recharge.")
        shot("chat-error")
        model.replies += answer("Hi.")
        ui.onNodeWithText("Try again").performClick()
        waitFor("Hi.")
        assertEquals(1, app.services.assistant.turns.value.size)
    }

    @Test fun stoppingEndsTheQuestionForGood() {
        signedUp()
        waitFor("Dinner 0")
        ui.onNodeWithContentDescription("Ask AI").performClick()
        waitFor("What would you like to know?")
        model.replies += "wait:" + answer("Too late.")
        type("Hello")
        waitFor("Thinking")
        ui.onNodeWithContentDescription("Stop").performClick()
        waitFor("Stopped")
        model.gate.countDown()
        model.replies += answer("Second.")
        type("Again")
        waitFor("Second.")
        assertEquals(listOf(null, "Second."), app.services.assistant.turns.value.map { it.answer })
        // The stopped question is not part of the conversation.
        assertEquals(2, model.requests.last().second.getValue("messages").jsonArray.size)
    }

    @Test fun providersWithTheirOwnRules() {
        signedUp()
        waitFor("Dinner 0")
        val a = app.services.assistant
        fun ask(q: String) { a.ask(q); ui.waitUntil(10_000) { !a.turns.value.last().isRunning } }
        fun sent() = model.requests.last().second
        // Gemini signs its tool calls and wants the signature back.
        model.replies += """{"choices":[{"message":{"role":"assistant","tool_calls":[{"id":"c1","type":"function","extra_content":{"google":{"thought_signature":"sig"}},"function":{"name":"get_totals","arguments":"{}"}}]}}]}"""
        model.replies += answer("Signed.")
        ask("One")
        assertEquals("Signed.", a.turns.value.last().answer)
        val back = sent().getValue("messages").jsonArray[2].jsonObject.getValue("tool_calls").jsonArray[0].jsonObject
        assertEquals("sig", back.getValue("extra_content").jsonObject.getValue("google").jsonObject.getValue("thought_signature").jsonPrimitive.content)
        assertNull(sent()["reasoning_effort"])

        // OpenAI's newer models want thinking off when there are tools. That is remembered.
        val refusal = """400:{"error":{"message":"Function tools with reasoning_effort are not supported for this model. Use /v1/responses or set reasoning_effort to 'none'."}}"""
        model.replies += refusal
        model.replies += answer("No thinking.")
        ask("Two")
        assertEquals("No thinking.", a.turns.value.last().answer)
        assertEquals("none", sent().getValue("reasoning_effort").jsonPrimitive.content)
        val before = model.requests.size
        model.replies += answer("Remembered.")
        ask("Three")
        assertEquals("Remembered.", a.turns.value.last().answer)
        assertEquals(before + 1, model.requests.size)

        // Some can't be used at all.
        app.services.assistantSettings.save("https://ai.example/v1", "too-new", "")
        model.replies += refusal
        model.replies += "400:" + """{"error":{"message":"Unsupported value: 'reasoning_effort' does not support 'none' with this model."}}"""
        ask("Four")
        assertTrue(a.turns.value.last().error!!, a.turns.value.last().error!!.startsWith("This model can't use this app's tools."))
    }

    @Test fun everyProviderCanBeChosen() {
        waitFor("Dinner 0")
        ui.onNodeWithContentDescription("Ask AI").performClick()
        waitFor("Ask questions about your records")
        ui.onNodeWithText("Set up").performClick()
        ui.onNodeWithText("Gemini").performClick()
        ui.onNodeWithText("API key").performTextInput("gemini-key")
        ui.onNodeWithText("Claude").performClick()
        ui.onNodeWithText("claude-haiku-5-5").assertExists()
        // The key typed for Gemini is gone.
        ui.onNodeWithText("Save and test").assertIsNotEnabled()
        ui.onNodeWithText("API key").performTextInput("claude-key")
        shot("chat-providers")
        model.replies += answer("OK")
        ui.onNodeWithText("Save and test").performClick()
        waitFor("It works. claude-haiku-5-5 answered.")
        assertEquals("https://api.anthropic.com/v1/chat/completions", model.requests.last().first)
        assertEquals(listOf<String?>("Bearer claude-key"), model.keys)
        ui.onNodeWithText("Other").performClick()
        ui.onNodeWithText("claude-haiku-5-5").assertDoesNotExist()
        ui.onNodeWithText("Address").assertExists()
    }

    @Test fun aKeyIsNotSentToAnotherProvider() {
        signedUp()
        val s = app.services.assistantSettings
        s.save("https://ai.example/v2/chat/completions/", "other", "")
        assertEquals("https://ai.example/v2", s.connection()!!.address)
        assertEquals("secret-key", s.connection()!!.key)
        s.save("https://elsewhere.example/v1", "other", "")
        assertNull(s.connection())
        assertFalse(s.ready.value)
        assertNull(AssistantSettings.parseAddress("http://ai.example/v1"))
    }
}

/** Answers with the next scripted reply, "status:body", "wait:body" (held until [gate] opens) or a body, and remembers what it was sent. */
class ScriptedModel : Interceptor {
    val replies = ArrayDeque<String>()
    val requests = mutableListOf<Pair<String, JsonObject>>()
    val gate = java.util.concurrent.CountDownLatch(1)
    val keys = mutableListOf<String?>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val res = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("")
        if (!req.url.encodedPath.endsWith("/chat/completions")) return res.code(404).body("".toResponseBody()).build()
        requests += req.url.toString() to Json.parseToJsonElement(Buffer().also { req.body!!.writeTo(it) }.readUtf8()).jsonObject
        keys += req.header("Authorization")
        val held = replies.first().startsWith("wait:")
        val next = replies.removeFirst().removePrefix("wait:")
        if (held) runCatching { gate.await(10, java.util.concurrent.TimeUnit.SECONDS) }
        val status = Regex("^(\\d{3}):").find(next)
        return res.code(status?.groupValues?.get(1)?.toInt() ?: 200)
            .body(next.removePrefix(status?.value.orEmpty()).toResponseBody("application/json".toMediaType())).build()
    }
}

class ChatTestApp : MonelogApp() {
    val model = ScriptedModel()
    override fun onCreate() {}
    fun start() {
        WorkManagerTestInitHelper.initializeTestWorkManager(this)
        // The Android Keystore is not there in these tests.
        val vault = object : KeyVault {
            override fun encrypt(text: String) = text.reversed()
            override fun decrypt(stored: String) = stored.reversed()
        }
        services = Services(this, OkHttpClient.Builder().addInterceptor(model).build(), vault)
        services.prefs.setLocationsOn(false)
    }
}
