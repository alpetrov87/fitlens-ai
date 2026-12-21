# Weekly training plan

Open **Today's workout** on Home, or **Weekly plan** from Winter Training or Training Balance. The plan is available in both seasonal modes. Each ISO week runs Monday through Sunday. Use Previous, Current, Next, or Jump to date.

- Select **Add** on a default day to save a session. Edit its date to move it. If the destination already has a session, review the conflict before confirming. Completed and linked destinations are protected. Moving a linked session preserves its Garmin link after confirmation.
- Keep a day planned or mark it skipped, replaced, or completed manually. A rest day fulfills the plan as scheduled. A conditional day can keep duration and intensity unknown. An optional alternative becomes the primary session only when you select **Use as primary** and save.
- Select a local workout by name and revision. Import hints are displayed as text for this choice. Archived assignments remain visible on historical days. Exercise restrictions, equipment, and the home duration limit constrain new assignments.

## ChatGPT JSON

Use [weekly-plan-v1.schema.json](weekly-plan-v1.schema.json) and the [December example](../app/src/test/resources/weekly-plan-2026-12-21.json). Ask ChatGPT for one `bair.weekly-plan` document, version `1`, with seven date rows. The example uses `Europe/Sofia`, keeps Saturday as rest with an optional run, and leaves Sunday's conditional skiing duration and intensity open.

Paste the JSON or open a JSON file using Android's file picker. Preview the seven rows, then confirm. Days without a saved session start from the default schedule. Saved conflicts default to keeping their sessions. Select days individually or use **Replace all eligible planned sessions**, and use **Clear selection** to reset the choices. Today and future dates are eligible when the saved session is planned or replaced and unlinked. Past, skipped, completed and linked sessions are protected. A change to the previewed week, eligibility or the home limit requires another review. The confirmation shows added, replaced and kept counts. Reimporting identical data leaves the sessions as saved.

Use **Copy JSON** or **Save JSON file** for the selected week. Export fills dates without saved sessions from the default schedule. It includes plan content and template hints. Completion, Garmin activity links, ignored links, and local template assignments live in the app's private store. The existing single-workout Garmin importer uses its own format.

Validation messages identify the field, with a row index and date when available. Documents must contain seven consecutive unique ISO dates starting on a Monday and a timezone from the device's IANA database. Use integer durations with `min <= max`, `0–0` for rest, and `1–600` for other stated ranges. Use `null` for an unresolved duration or intensity. Home sessions and alternatives also respect the current home limit. Titles and notes are limited to 120 and 500 characters respectively. Files must be UTF-8 and at most 128 KiB. Unknown fields, duplicate object keys, URLs, credentials, and completion data are rejected. The app enforces cross-field and device-dependent checks beyond JSON Schema.

## Storage and Garmin matching

Schema 3 extends the private `winter_training/plan` entry. Older schemas 0–2 are read in place. Old minutes become a fixed range and historical links, template revisions, workouts, body logs, settings, and adaptive data are preserved. A successful edit writes the updated plan atomically. An unsupported storage schema is rejected without replacing the existing plan. The weekly workflow works offline.

Confirming an import or saving a session edit checks the existing Garmin history cache immediately. A Garmin history sync refreshes the matching results while the training screen is open. If Garmin provides a UTC start, it is converted into the session's IANA zone. Older cached entries use Garmin's recorded local date. An eligible planned date must be covered by the sync window and on or before today. An unclaimed activity must have a compatible sport, a positive duration and no competing compatible or unknown-sport entry. Fixed targets allow the larger of 5 minutes or 25% on either side. Ranges allow 5 minutes beyond each endpoint. Ski touring and alpine skiing are distinct, as are HIIT and general strength. Unknown-duration conditional sessions, skipped days, and rest require no automatic link. No weather observation changes the saved plan.

The weekly screen explains why an eligible saved session could not be matched automatically. Manual matching shows same-day candidates and requires confirmation for a different or unknown sport. Unlinking records the dismissed activity ID and leaves manual completion. A linked activity can stay linked after the cached record expires. Its metrics appear only when the import provides them. The training report shows the current and next week separately from upcoming races and excludes rest, conditional sessions, and optional alternatives from required-session adherence.

## Verification

Run the Android unit tests, lint, and debug build:

```sh
./gradlew --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
node scripts/test-garmin-workout-session.cjs
node scripts/test-utmb-browser.cjs
```

On an Android device, check both languages and both themes, the three weekly-plan entry points, offline paste/file import, a restart, switching winter mode, and an in-place update with the same signing key. Confirm existing race selection and upcoming race display, MFP diary, and Garmin history. The weekly plan does not send workouts to Garmin.
