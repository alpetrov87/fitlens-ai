# ChatGPT → FitLens → Garmin

In FitLens, open **Зимна подготовка → Тренировки → Импорт от ChatGPT за Garmin**. Paste the [18-minute bAIr sample](../app/src/test/resources/bair-18min.json) and select **Провери и прегледай**. The total is 120 seconds of warmup plus four rounds of four 40-second exercises with a 20-second rest after each. Rep-based duration is an estimate based on seconds per repetition.

Choose **Запази Garmin FIT** to export the reviewed workout. On a device that supports USB workout import, copy the file to the device's `Garmin/NewFiles` folder, disconnect safely and check Workouts under the corresponding activity profile. The FIT decoder verifies the structure and catalog fields. Enduro 3 import and profile support still need a device check. [Garmin workout file format](https://developer.garmin.com/fit/file-types/workout/)

## JSON v1

The [JSON Schema](garmin-workout-v1.schema.json) describes the import format. The app also checks expanded duration and step count. The root fields are `version` (1), `name` (1–80 characters), `sport` (`strength` or `hiit`), `warmupSeconds` (1–600), `groups` (1–12), and optional `cooldownSeconds` (1–600). Each group contains `rounds` (1–12) and a `steps` array (1–24). Each group needs at least one exercise. Edit the JSON and re-preview to make changes.

| Step | Required fields | Optional |
| --- | --- | --- |
| Timed exercise | `type: "exercise"`, `exerciseId`, `seconds` (1–600) | |
| Strength reps | `type: "exercise"`, `exerciseId`, `reps` (1–100) | `secondsPerRep` (1–10, defaults to 3) |
| Rest | `type: "rest"`, `seconds` (1–600) | |

Supported exercise IDs and Garmin FIT profile mappings are `squat` (28, 61), `push_up` (22, 77), `lunge` (17, 32), `plank` (19, 43, timed only), and `band_row` (37, 35). Repeated groups expand to a maximum of 50 steps and 120 minutes overall. Nested groups, unknown keys, and unrecognized exercises fail validation. This is a separate import format from the existing winter template JSON. It does not change template settings or MFP.

## Garmin Connect upload

The in-app browser-session workflow uses Garmin's own sign-in and can run without a backend when the session probe succeeds. [Browser-session setup and limitations](GARMIN-WEB-WORKOUT.md)

### Optional Garmin Training API gateway

Garmin documents Personal API credentials as pull-only. The Personal API's workout route reads workouts linked to an activity. Garmin publishes workouts through its Training API under the appropriate developer program access. The repo has no Training API application credentials or upload backend. The existing Garmin authentication stays in place for Personal API reads. [Personal API schema](https://developer.garmin.com/gc-developer-program/personal/swagger-docs) · [Garmin Training API](https://developer.garmin.com/gc-developer-program/enterprise/training-api/)

An approved deployment can expose the following gateway contract. The default APK has no gateway configured and offers FIT export from the preview.

1. Deploy an HTTPS gateway using Garmin's approved Training API integration and pair each gateway account with its Garmin account through consent. Keep Garmin credentials and refresh tokens on the gateway.
2. Build the Android app with `-PfitlensWorkoutGateway=https://gateway.example/v1/workouts`. This public URL is included in the APK. Issue a short-lived gateway token to each user for the app's masked input. The app keeps the token in memory and clears it after success.
3. Accept POST with the normalized v1 JSON body. Mapped exercise steps contain both `garminCategory` and `garminExercise`. Validate the input, supported capabilities and the authenticated account on the server. Use the approved API's documented workout creation operations. Do not schedule or overwrite a workout.
4. Reserve the `Idempotency-Key` under the authenticated account and normalized workout **before** any Garmin mutation. Persist the final Garmin workout ID and replay that result for the same key. Return 202 or 409 while the outcome is uncertain. Reconcile uncertain attempts with Garmin before retrying upstream. A transport failure is never proof that no workout was created.
5. Return 200/201 with `{"workoutId":"12345"}` only after a confirmed Garmin creation. Use 401/403 for authentication failures and 400/422 for invalid or unsupported requests. The app checks the returned ID. Open the resulting workout in Garmin Connect and choose Send to Device for Enduro 3.

The gateway contract is exercised with mocked HTTP responses. The gateway itself and Garmin account consent are deployment dependencies.
