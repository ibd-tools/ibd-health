# Changelog

The same texts as in the release notes. Versions follow the tags in this repository.

## 1.6

- TalkBack: statistics of a lab value are read one entry at a time instead of in small pieces
- TalkBack: charts also say when the lowest and highest values were, the reference range and the course of the values
- English: categories of lab values are translated
- The PDF summary for a visit is no longer stored among the reports; share it or save it after creating it
- Treatment target and trends: days with only a bowel movement no longer count as pain-free if no symptoms are being recorded; assumed days are named
- A high calprotectin or CRP, or a low haemoglobin or albumin, stays visible as a hint for up to a year if no newer value follows
- Weight hint also for a loss of more than 10 % over more than 6 months
- Week overview: a week with blood on one day is highlighted
- Lab matrix: “<50” with a limit of 50 is green, “>50” is marked as too high
- Iron values: shown side by side with a mark beyond a limit, no longer with a conclusion; other units are converted
- Alerts for pulse, HRV, steps and bowel movements only for shifts over several weeks
- Medications: optional week for the first dose after the induction
- Lab values by therapy: median and range only, no calculated effect
- Links between lab values and long-term trends: far fewer chance findings
- The time between two raised calprotectin or CRP values counts as inflamed, so that a slow relapse does not become the usual state
- A value that is back within its range is no longer listed as a lab alert; the card also says how many lab values are out of range
- Labs: far-off values are highlighted only if the details say the same
- Days since the last blood: also shows on how many days something was recorded
- An intended weight loss is no longer shown in red anywhere; a slip in the first entry no longer causes a hint
- Lab values below 0.1 can be told apart in the history
- If lab changes are not ignored, baseline and trend use only the current lab for every value
- Longer-term changes: new method that finds clear changes more often and also reports gradual ones
- Profile: date of birth, and a medical history with operations and complications, also past ones; open it from the settings too
- After removal of part of the bowel, with a stoma or pouch, or if it is unclear whether it is Crohn’s disease or ulcerative colitis, the treatment target shows numbers without judging them
- Reports: optional result for endoscopy, ultrasound, MRI and histology, as an assessment, a score or both; shown in the list, in the PDF summary and next to the treatment target
- General note on when not to wait for the next appointment, at the first start and on the Flares page
- Reports: share a PDF or photo from another app; damaged and password-protected files are named before the form opens
- Flares: confirmed by histology, or by ultrasound or MRI
- Backup: recently deleted reports travel with their files; a failure in medications no longer discards the lab values
- Import: a number that was probably misread is shown with a suggestion and has to be confirmed; so do numbers with a space and a mark that contradicts the reference range
- Import: tables with several dates use the newest column; if the table is not understood, the values are locked until you check them
- Import: clearer questions about uncertain tests, more English test names, mmol/mol and mEq/L handled correctly
- Import: the date of birth from the profile is never proposed as the date of a report
- An interrupted CSV copy is recognised and completed
- PDF summary: column headings on every page, current medications first, a change of laboratory is visible for calprotectin
- PDF summary: values the laboratory marked as very high, very low or only as abnormal show the direction as an arrow where it is known
- Labs: several values from the same day count as one for the trend arrow in the list, as in the details
- Longer-term changes: a share of days can no longer change by more than 100 %
- Body: the comparison with the weeks before is shown as numbers, without an arrow
- With the app lock on, the bowel movement widget confirms only with “Entry saved”
- Sources: German S3 guideline on ulcerative colitis added for iron; a statement about calprotectin that could not be checked removed
- Newer version of the encryption library used for protected PDFs
- Notifications: Android asks for the permission only after you tap “Allow”, no longer on first opening Tracking
- Recording: a button for yesterday, the chosen Bristol type is easier to see, more time to add blood or mucus; a tap beside the window no longer discards the input
- Flares: a new flare starts as ongoing, ending one can be undone, and the form says what is missing before it can be saved
- Backup: show the password while typing, clear messages if it is too short or does not match, one question from Health Connect instead of two, and the language is restored with the settings
- Labs: enter a value by hand or restore a backup right from the empty list; deleting a value can be undone at once
- Lab matrix: normal values stay green unless they are close to a limit; no column is cut off at the newest dates
- History: the chosen period is marked and its dates are shown above the charts
- Large font: week overview, chart titles, language selection and the bottom bar are no longer cut off

## 1.5

- Accessibility: charts, tables and lists can be used with TalkBack; larger touch areas, headings to jump between
- Hint after weight loss of more than 5 % within 6 months, with a source; mark it as intended or unintended, also shown in the PDF summary
- Links between lab values: now a page of its own below the lab matrix, first in words, figures on request
- Numbers on coloured cells are easier to read

## 1.4 (2026-12-26)

- Blood and mucus can also be recorded as symptoms, without a bowel movement; both ways count the same
- Symptoms next to the treatment target for Crohn’s disease or ulcerative colitis
- New in History: weight, woken at night, strong urge, not in time
- Days since the last blood
- Strongest symptom per day instead of a sum
- Removed: LF/HF, SDNN and mean Bristol as trends

## 1.3 (2026-12-26)

- Import reads screenshots of the NHS App, Patients Know Best, HealtheLife and MyChart
- Labcorp and Quest reports: test names and percentages are recognised
- More English test names, e.g. “Serum ferritin level”
- Entries in an open form are kept if Android closes the app in the background
- German: decimal comma throughout
- History: medication strips are no longer hidden by the title

## 1.2 (2026-12-26)

- English: test names are shown in English (UK spelling), dates with the day first
- Search finds the German and the English name
- Import reads English-language lab reports: names, units and dates; whatever is not certain has to be confirmed
- “1,250” on an English report is no longer read as 1.25 without asking
- Calcium in mg/dl is converted
- Photos of reports need less memory; if text recognition fails, the app now says so

## 1.1 (2026-12-25)

- Changed or deleted lab values show up at once, also in chart and statistics
- Range slider: no more accidental changes while scrolling, thumbs at the screen edge can be dragged
- Entered values are kept when you tap beside the window
- Fewer steps after saving a value, date picker when editing
- English: remaining German texts translated
- Tabs readable with large font and on narrow phones
- Older body data that appears in Health Connect later is now picked up

## 1.0 (2026-12-25)

First release.
