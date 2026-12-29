# Secure Insights 0.27.0

## Reader setup

Use Settings → bAIr Backend → Existing VPN required. Turn on the owner-managed VPN and enable its route for the backend and DNS resolver. Enter the HTTPS origin, archive timezone and a dedicated read-only token on the device. Use a trusted device and keyboard. The token editor disables autofill and content capture, requests no personalized learning or suggestions, and uses a secure Android window.

Authenticated local import is blocked. The production app has no authenticated local IPC or owner-device provisioning channel. A file-picker flow for a raw token would require a plaintext source document. No importer, exported receiver or provisioning shell command is provided. A separate design should authenticate the owner and device and bind the transfer to an explicitly confirmed origin/account.

Android Keystore and no-backup storage hold the connection. Android 8–9 require routed VPN DNS even with a numeric origin. On newer releases, Android parses numeric addresses without DNS. Changes to VPN routes, DNS servers or the Private DNS hostname invalidate the active request. Actual routing and keyboard behavior require device verification.

## Available data

| Data | Archive | Local Android |
|---|---|---|
| Daily sleep, HRV, RHR | Unavailable as a durable time series | Cached Garmin recovery, date and sample counts in Recovery |
| Recent activity detail | No durable list or latest activity lookup | Cached Garmin activities and today's activity records |
| Historical health | Sleep seconds, HRV ms and RHR bpm averages with sample counts | Cached individual days where available |
| Historical activity | 7/28/90-day counts, timer seconds, distance meters and elevation gain meters, overall and by sport | Duration, distance, ascent and HR when available |
| Native sport metrics | No SWOLF, cadence, pace or interval detail in the durable summary | Comparison uses existing compatible fields only |
| Coverage | Independent activity and wellness days, v1/v2 enumeration evidence through yesterday in the configured timezone | Observed records alone cannot demonstrate complete coverage |

Archive metrics remain historical and stale after a fresh network retrieval. A measured zero is displayed as zero. Unknown values stay unknown. Archive and local sources are never added together. The archive cache ends with the app process.

Local volume uses finite nonnegative recorded seconds for distinct positive activity IDs divided by 60. Seven-day blocks run from the selected local start date. The last block can be shorter. Two equal-length non-overlapping closed periods end yesterday and immediately before the recent period. They compare observed volume; blank values indicate no measured duration. No missing day is imputed. Compare activities with distinct IDs and matching sport and provider type. Differences are comparison minus baseline. Percent change divides by baseline only when positive. A difference is descriptive and does not establish a change in fitness.

## Verification

The Android workflow runs `./gradlew --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`. Install the CI APK in place only after checking signing compatibility and a higher version code.

- Verify existing records, training plans, Garmin, MFP, calendar, race profiles and workout import after updating.
- On cellular, check VPN required mode, valid and mismatched TLS identity, 7/28/90-day coverage, and wrong or expired token handling.
- Turn off VPN before and during retrieval. Change DNS during retrieval. Check cancellation, no direct fallback and correctly labelled offline cache.
- Confirm keyboard flags, autofill exclusion and screenshot protection with synthetic input on the device. Review report preview for source separation.
