# Monelog

A personal-finance calendar for Android.

Kotlin + Jetpack Compose. Application id `com.monelog.app`.

<p>
  <img src="docs/screenshots/feed.png" width="19%" alt="Calendar feed" />
  <img src="docs/screenshots/analytics-summary.png" width="19%" alt="Analytics summary" />
  <img src="docs/screenshots/analytics-charts.png" width="19%" alt="Expenses by month and by category" />
  <img src="docs/screenshots/analytics-by-category.png" width="19%" alt="Expenses by month and category" />
  <img src="docs/screenshots/categories.png" width="19%" alt="Categories" />
</p>

- **Calendar feed**: month chips, month balance, income/expense cards (tap to filter), records grouped by day with daily totals.
- **Add/edit**: + opens a speed dial with your most-used categories, Expense and Income. Form: category, name, amount with calculator, currency chips, date, time, note, and repeat (daily, weekly, monthly, last day of the month; never, after N times or on a date).
- **Recurring records**: occurrences up to today are saved as real records linked to their rule; future ones are shown from the rule. Edit or delete one occurrence or the rest of the series.
- **Search**: keywords across name, note, category and amount, with filters for text (contains, starts with, ends with, exact), dates, amounts, type, category, place and currency. Every search is one plain query that can also be written as JSON; see `docs/search.md`.
- **Analytics**: opens on the month the feed is showing, or on one category when its icon in the feed is tapped. Period, category (show only some, or exclude some) and currency filters; records still to come are listed apart and counted on request; totals, savings, expense-to-income ratio and insights; charts by month or day, by category, by month and category, and over time by day, week or month, with captions that hide a category. With a category filter on, the records behind it are listed.
- **Locations** (optional): asked once with an explanation, and off until you say yes. While it is on, a new record dated today gets the phone's position, only while the app is on screen. City, region and country come from Android's own lookup and can be corrected by hand. Past records get a location one by one in Edit, or many at once from Search (Select), with undo. Analytics and Search filter by country, region or city, and Analytics has a map (MapLibre with OpenFreeMap tiles, no key or account) that follows the filters. A "Not Now" is followed by one reminder after two weeks. Locations have a table of their own; Settings can turn them off and delete them all.
- **Ask AI**: questions about your records in your own words, answered by the AI provider you connect with your own API key. It can also show lists of records and charts, and open Analytics on the same filters. It reads through tools that run on the phone, and can't change anything; see `docs/assistant.md`.
- **Categories**: expense/income lists, add, rename, icon, colour, reorder, delete when unused. A fresh install starts with a set of common categories.
- **Currencies**: a main currency and up to a few secondary ones shown under every record, each converted at **that record's day's rate** from the free fawazahmed0 currency-api, cached per day.
- **Data**: import CSV (records already in the app are skipped; a template can be saved and opened from Settings) and export CSV, either everything or a date range, with the city, region, country and position of each record that has a location. Optionally, a history file named by `seed.file=…` in `local.properties` is bundled at build time and imported on first launch with stable ids; it is never part of this repo.
- **Sync**: every write goes to an `outbox` table; a WorkManager job pushes it to Supabase (PostgREST upsert) when online, then pulls server changes since the last pull. See `supabase/SETUP.md` and `supabase/schema.sql`.

Build: `./gradlew :app:installDebug` (with Android Studio's JDK as `JAVA_HOME`).
Supabase defaults can be built in through `local.properties`: `supabase.url=…` and `supabase.key=…`. To build without any bundled history, run `./gradlew assembleDebug -PnoSeed`.
