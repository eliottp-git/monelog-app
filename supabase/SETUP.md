# Supabase setup for Monelog

The app works fully offline without this. Supabase adds a cloud backup and sync. Changes made offline wait in a queue on the phone and upload when you're back online.

1. **Create a project.** Go to https://supabase.com/dashboard, sign in, and click **New project**. Pick a name (e.g. `monelog`), set a database password (save it in your password manager; the app never needs it), and pick the region closest to you. Wait about 2 minutes for it to start.
2. **Create the tables.** In the left sidebar open **SQL Editor** → **New query**. Paste the whole of `supabase/schema.sql` from this folder and click **Run**. You should see "Success. No rows returned". This creates `transactions` and `categories`, with row-level security so only your signed-in account can read or write your rows.
3. **Check the tables are exposed.** Open **Table Editor**: both tables should be listed with a "RLS enabled" badge. If your project has **Project Settings → Data API** with an exposed-schemas list, make sure `public` is in it (it is by default).
4. **Turn off email confirmation (simplest).** Open **Authentication → Sign In / Providers → Email**, and switch off **Confirm email**, then Save. (If you keep it on, you'll need to tap the link in the confirmation email before your first sign-in.)
5. **Copy two values.** Open **Project Settings → API Keys** (or click **Connect** at the top):
   - the **Project URL**, like `https://abcdefgh.supabase.co`
   - the **Publishable key**, starting `sb_publishable_…` (the legacy `anon` key also works). This key is meant to live in apps; RLS protects the data. Never use the **secret** key in the app.
6. **Connect the app.** Either put the URL and key in `local.properties` (`supabase.url=…`, `supabase.key=…`) before building, or on the phone open Monelog → profile icon (top left) → **Cloud sync**, paste both, enter your email and a password (6+ characters), and tap **Create account**. The first sync uploads your imported records and categories; it takes a few seconds.
7. **Check it worked.** In Supabase, **Table Editor → transactions** should show your records. In the app, Settings → Cloud sync shows a green "Everything is backed up".

On a second phone or after a reinstall, sign in with the same email and password: the app pulls everything back down. Imported history is uploaded insert-only, so it never overwrites edits already in the cloud.

## Updating an existing project

`schema.sql` always holds the full, current schema. If your project was set up before a change, run the matching file in `migrations/` once in the SQL Editor:

- `migrations/002_recurring.sql`: recurring expenses and income (adds the `recurrences` table and the `base_id` / `base_date` columns on `transactions`).
- `migrations/003_locations.sql`: locations (adds the `transaction_locations` table; nothing else changes). Until it is run, everything else syncs as before and locations stay on the phone; they upload on the first sync after it.
