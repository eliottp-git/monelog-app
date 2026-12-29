# AI assistant

"Ask AI" answers questions about the records, such as "How much did I spend on food last month?". Each person connects their own AI provider in Settings, AI assistant: any provider that accepts OpenAI's chat completions format and supports tools.

## How a question is answered

1. The app sends the provider the question, short instructions (today's date, the main currency, how to answer) and a list of **tools**: functions it can run, each described by a name, a purpose and its inputs. No records are sent yet.
2. Instead of answering, the model can reply "run `get_totals` with these inputs". It never runs anything itself.
3. The app runs the tool on this phone's records and sends the result back.
4. Steps 2 and 3 repeat until the model has what it needs and answers in words. After 10 requests the app gives up.

The provider keeps nothing between requests, so every request carries the conversation so far. The oldest questions are dropped when it gets long. The conversation is kept in memory only and is gone when the app closes.

All sums are done by the app, not by the model. "Based on" under an answer shows each tool that was used, its inputs and exactly what was sent back.

The instructions also keep the model to the records: it declines anything else, such as a recipe, in one sentence. This is a request to the model and not a lock, so how well it holds depends on the model.

## Providers

Settings has shortcuts for Z.ai, Claude, Gemini, OpenAI, DeepSeek, Mistral, Grok, Groq and OpenRouter. "Other" takes any https address that accepts the same format. All of them get the same request, with two things to know:

- Newer OpenAI models refuse tools in this format unless `reasoning_effort` is `none`. When a provider answers with that error, the app asks again with it. Some of OpenAI's largest models only take tools in OpenAI's own newer format, which the app doesn't speak; "Save and test" says so.
- Gemini puts a signature inside each tool call and refuses the next request without it. The app sends tool calls back exactly as they came.

Anthropic describes its OpenAI-compatible address as meant mainly for testing and comparing models.

## Tools

All of them only read. They can filter by period, type, category (or all but some), words anywhere in the record, text in the name or note, the currency it was entered in, the place the record was made, and amount. They are described in `app/src/main/assets/assistant-tools.json`, apart from the code, so that another program can offer the same ones. `inputs` at the top describes the inputs that several tools share; a tool lists the ones it takes, and adds or replaces some in `own`.

| Tool | What it returns |
|---|---|
| `list_categories` | Category names, type, parent and number of records |
| `list_places` | Countries, regions and cities with records, and how many records have no location |
| `search_records` | Matching records, with the count and total of all matches |
| `get_totals` | Income, expenses, net, and the average expense per day and per record |
| `get_breakdown` | Totals by category, record name, country, region, city, day, week or month |
| `compare_periods` | The change between two periods, overall and by category |
| `get_top_records` | The biggest records |

Three more put something on the screen under the answer. They are marked `app_only`, as they mean nothing outside this app:

| Tool | What it shows |
|---|---|
| `show_records` | A scrollable list of every matching record; tapping one opens it. Amounts are in the main currency, with the other currencies chosen in Settings below. |
| `show_chart` | Totals per day, week or month as bars, or a line per category. Drawn with the charts of the Analytics screen. |
| `show_analytics_button` | A button that opens Analytics on the same period, categories, places and currencies. A chart gets one by itself when Analytics can filter the same way. |

These cards hold the filters and not the figures, so they follow later changes to the records.

Amounts are converted to the main currency chosen in Settings, at each record's own day's rate. Records after today are left out unless asked for. Anything that makes a figure incomplete, such as a missing exchange rate or a period that is not over, is returned in `notes`. A wrong input returns `{"error": …}` saying what to fix, so the model can try again.

## Places

A place goes to the provider only as a name, and only when a question is about places: from `list_places`, a place filter, or a split by country, region or city. Single records are sent without their place, and positions (latitude and longitude) are never sent.

The model gives places by name: "Spain", "Granada", or "Granada, Spain". When one name fits two places in different countries or regions, the tool returns an error that lists them. When a place filter is on, `notes` says how many other records match everything else but have no location, so a figure that may be too low is not passed off as complete.

## The API key

The key is encrypted with AES-256-GCM before it is saved. The encryption key is made and held by the Android Keystore, which lets the app use it but never read it. The API key is only sent to the address it was entered for, over https; changing to another provider's address asks for a new key.

## Where it lives

In `app/src/main/java/com/monelog/app/assistant`: `Assistant` (the conversation and the loop above), `ChatApi` (one request to the provider), `RecordTools` (runs the tools), `AssistantSettings` and `KeyVault` (address, model and encrypted key). The screens are in `ui/assistant`.
