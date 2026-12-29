# Search

Every search in the app is a `TransactionQuery`: plain data that says what to find. The search screen fills one in. Another caller, such as an assistant, can send the same thing as JSON and get the same results:

```kotlin
val result = services.search.search(TransactionQuery.fromJson(json))
```

A server that has the records in Postgres can accept the same JSON, but has to run it itself.

## Fields

All fields are optional, and every one that is set must match. `{}` finds every record up to today.

| Field | Meaning |
|---|---|
| `keywords` | Words that must all appear in the name, note or category, in any order. `"Quotes"` keep words together. A number also finds amounts as entered (not converted), with decimals optional: `1,400` finds 1,400.66 but not 14,000. |
| `text_rules` | List of `{field, op, value}`. `field`: `any` (default), `name`, `note`, `category`. `op`: `contains` (default), `not_contains`, `starts_with`, `ends_with`, `equals`, `not_equals`. |
| `match_rules` | `all` (default) or `any` of the text rules |
| `from`, `to` | First and last day, both included, as `yyyy-MM-dd` |
| `min_amount`, `max_amount` | Both included. Amounts are positive for income and expenses alike. |
| `amount_currency` | Compare amounts converted to this currency at each record's day's rate. Left out: the amount as entered. |
| `type` | `all` (default), `expense`, `income` |
| `category_ids` | Any of these categories, subcategories included. To go by name, use a text rule on `category`. |
| `exclude_category_ids` | Leave out these categories, subcategories included |
| `currencies` | Entered in any of these currencies |
| `places` | Made in any of these places: a country (`ES`), a region (`ES/andalusia`) or a city (`ES/andalusia/granada`), names in lower case with letters and digits only. `none` is records without a location. |
| `include_upcoming` | Also return records after today, including repeats that have not happened yet. Default `false`; the result says how many were left out. |
| `sort` | `newest` (default), `oldest`, `highest_amount`, `lowest_amount` (amounts compared in the main currency) |
| `limit`, `offset` | One page of matches. The count and totals always cover every match. |

Text ignores case, accents and extra spaces.

## Examples

Coffee over 5 in the first quarter, dearest first:

```json
{"keywords": "coffee", "from": "2026-01-01", "to": "2026-03-31", "min_amount": 5, "sort": "highest_amount"}
```

Names that start with "Hotel" or notes that mention a trip, expenses only:

```json
{
  "type": "expense",
  "match_rules": "any",
  "text_rules": [
    {"field": "name", "op": "starts_with", "value": "Hotel"},
    {"field": "note", "op": "contains", "value": "trip"}
  ]
}
```

## Errors

A misspelled field, an unknown value, a bad date or a range that is the wrong way round throws `InvalidQueryException`, whose `problems` say what to fix. Nothing is silently ignored.

## Where it lives

`TransactionQuery` (the format), `TransactionSearch` (the matching, with no Android or database in it) and `SearchService` (reads this phone's records) are in `app/src/main/java/com/monelog/app/search`.
