# Winter training interface

The existing Home → Winter training entry opens a dashboard. **View workout** opens the current recommendation and its steps. **Another workout** opens a sheet for the available time, venue and perceived fatigue. Weather and detailed recovery inputs are under the sheet's expanded options.

Six dashboard cards lead to Training Balance, Recovery, Workout Library, Muscle Profile, Project Belly and AI Reports. The settings icon opens grouped profile settings. Balance links to the weekly plan and opens the classification and feedback editor for an individual activity. The library separates workout details, creation, and imports. Android Back returns to the preceding winter screen or the app's original Home screen.

Project Belly opens a measurement sheet with weight and waist as the first fields. Timestamp, navel measurements and notes are optional details. Height and goals are under Settings. Report options include Compact and Full, with Markdown or plain text available under Export options. Full keeps the detailed cached Garmin activity and MyFitnessPal diary sections. The workout detail screen offers a readable Garmin checklist, JSON and the existing compatible FIT export.

## Smoke test

1. Open Winter training and check that all six cards work at a narrow width, with large text, in both languages and both themes. Verify that Back returns to the dashboard from each card, then to Home.
2. Open Another workout, change the time and venue, and review the recommendation and alternatives. Test profile defaults without selecting chips. Open the weather options to verify that manual conditions can be unset without clearing the provider reading.
3. Switch Balance between 7, 28 and 90 days. Open the existing weekly plan and a recorded activity. Change an alias or feedback, return to Balance and check the same record.
4. Open Winter A in the library. Inspect the steps, copy them, duplicate the workout and archive the duplicate. Confirm that the archived item is visible through the Archive filter. Check the existing import and FIT actions.
5. In Project Belly, save a weight-only or waist-only measurement. Confirm that the date was filled in, a single data point appears when that is all the history contains, and diary confirmations open separately.
6. Generate both report formats, preview and copy them, then repeat generation in airplane mode using cached data.

Compose previews cover these destinations in widths from 360 to 440 dp, Bulgarian and English, light and dark themes, larger fonts, missing inputs, one measurement and a long workout name. Preview fixtures live only in the UI preview file and do not write to storage. The muscle view uses clickable group cards with primary, secondary and unknown indicators. Charts leave gaps for missing observations. Body and recovery cards do not invent measurements.
