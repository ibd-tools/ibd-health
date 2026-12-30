# Changelog

The section of a version is also the text of its release. The format follows [Keep a Changelog](https://keepachangelog.com/1.1.0/), and versions follow the tags in this repository.

## [1.10] — 2026-12-30

The overview now shows at a glance when something was last checked, and files shared from other apps can go straight to the lab import.

### Added

- **Bands in the chart of Body Energy over time.** By week and month, a band behind each of the three lines shows ± 1 standard deviation of the daily values, and the typical spread is also given in words. Before, only the means were shown.
- **“Last checked” in the overview.** One card shows the last calprotectin and CRP with date and age, the last examination of each kind even if no result was entered, and the number of flares in the last 12 months. Tap a line to open the value or report. Before, this was spread over two cards, and reports without a result were missing.
- **Choose where a shared file goes.** A PDF or photo shared from another app can be stored as a report or go straight to the lab import. Before, it always went to the reports.
- **A button to Tracking on the page about access to Health Connect.** Before, the page only said in words that tracking works without it.
- **Topics to tap for the next appointment.** A new question can start from a list of common topics, such as urgency, side effects or vaccinations. Before, there was only an empty field.

### Changed

- **Round values on the logarithmic axes in “History”.** The axis now shows values such as 30, 100 and 300. Before, it showed 55, 148 and 403.
- **No Bristol type is preselected when adding details.** Before, type 4 was already chosen and could be saved by mistake. The quick entry stays one tap.
- **Calprotectin in the overview has the unit of the lab report.** Before, it was always given in µg/g, even if the lab wrote mg/kg. The number is the same in both.

### Fixed

- **No trend arrow beside a value that is far off in the other direction.** Before, an arrow pointing down could stand beside a sudden rise, because it describes the last twelve months.
- **The settings and other pages stay open when the language or font size changes.** Before, the app went back to the start page.
- **The last recorded dose says if it was outside the plan.** Before, it could seem to contradict the planned date below it.

## [1.9] — 2026-12-30

Body Energy can now be followed over weeks and months, not only one day at a time.

### Added

- **Body Energy over time.** Below the curve of a day, a chart now shows the highest and lowest value and the points used per day, week or month. Before, you could only look at one day at a time. The app calculates the days in the background and keeps the result; after that only new or changed days are calculated.

### Changed

- **The note under the observations in the overview is shorter:** numerical observations, not a diagnosis; the assessment is up to your healthcare providers.
- **German texts now write the form of address with a capital letter** (“Du”, “Dein”).

### Fixed

- **Swiping up or down over the curve of Body Energy scrolls the page.** Before, it moved the marker in the curve and the page stood still.
- **The legends of Body Energy and of the body charts move to the next line with large text.** Before, a long entry was squeezed into one letter per line.

## [1.8] — 2026-12-29

The app is easier to use with a screen reader: what belongs together is read in one go, so it takes fewer swipes. Nothing changes in how the app looks, apart from small details.

### Changed

- **A lab value is one sentence.** Name, value, date, reference range and trend are read in this order. Before, every row began with “Not selected” and the value came last.
- **Tables are read row by row.** In the lab matrix, the weekly overview and the heatmaps, every cell was a stop of its own.
- **Lines that belong together are one stop,** for example in Body Energy, the HRV measurement, recently deleted items and the figures on bowel movements.
- **Buttons say what they act on,** for example “Restore: CRP”. Before, several buttons had the same name.
- **The legends of Body Energy and of the body charts use the normal text colour;** only the square keeps the colour of the line. Before, faint colours made some of them hard to read.
- **The period of a lab chart can be moved, shortened and extended with TalkBack actions,** and is read as dates. Before, the slider announced a number of days.

### Fixed

- **Titles of all screens and most sections are headings,** so that you can jump between them. Many were missing.
- **Error messages are read out when they appear.** Before, you had to find them.
- **Arrows and marks in colour are spoken as words,** in the overview and in the lab list.
- **More tappable lines are at least 48 dp high,** for example suggestions when entering a value.

## [1.7] — 2026-12-28

Reports show how examinations of one kind developed, an optional daily check-in asks about symptoms, and fatigue has its own scale. Forms no longer lose what you entered, and a rare crash when opening the app is fixed.

### Added

- **A history for each type of examination.** Choose endoscopy, histology, ultrasound or MRI in Reports to see all examinations one below the other, with result and conclusion. A score with values on at least two days gets a chart; different scores are never combined.
- **Suggestions from the text of a report.** The app looks for named scores, such as “SES-CD 4”, and shows them with the passage they come from. Nothing is entered without a tap, and unclear or earlier values are left out.
- **An optional daily check-in.** A notification at a time you choose opens a short form for symptoms; before 12:00 it asks about the day before. It does not come on days marked as symptom-free or already answered. It is off until you turn it on under Reminders.
- **Fatigue from 0 to 4,** one value per day, with its own row in the symptom chart, its own track in History and a line in the PDF summary.
- **A date for a change of dose** in the form of a tablet, for example after the first weeks. It becomes a reminder; the daily rhythm stays as it is.
- **“Enter a value by hand” and “Recently deleted” at the top of the lab list.** Before, a value of a new parameter could be entered by hand only while the list was empty, and deleted values were found only under Reports and in the settings.

### Changed

- **Fatigue is no longer recorded from 1 to 3.** Earlier entries stay as they are, are labelled “Fatigue (1–3)” and are not converted.
- **The back gesture asks before it discards what you entered.** The question appears inside the form; a second back gesture or “Discard” closes it. Before, most forms closed at once.
- **The Bristol types are in one row** when recording a bowel movement with details, no longer in two.
- **Notes such as “not a diagnosis” take less room.** They are shorter, in small italics and below what they are about.

### Fixed

- **The app icon marks both values outside the reference range.** Before, only the one above it was marked.
- **A rare crash when opening the app is fixed.** It could happen when reports or flares were loaded in the background at the very moment the first screen was drawn; it was seen with the app lock on.
- **Changing the language or the font size keeps the open page and what you entered.** Before, some open forms were closed.
- **German: optional fields are labelled “optional”** and no longer “freiwillig”.

## [1.6] — 2026-12-28

Results of endoscopy, ultrasound, MRI and histology can be entered with a report, the profile has a medical history, and reports can be shared to the app from elsewhere. Import asks before it takes over a number that was probably misread. The insights rest on new methods with far fewer chance findings, and their wording says that they are statistical observations, not a diagnosis.

### Added

- **Results of examinations.** A report of an endoscopy, ultrasound, MRI or histology can carry its result, as an assessment, a score or both. It is shown in the list, in the PDF summary and next to the treatment target.
- **A medical history in the profile,** with date of birth, operations and complications, also past ones. The profile opens from the settings too.
- **Share a PDF or photo from another app** to file it as a report. Damaged and password-protected files are named before the form opens.
- **A note on when not to wait for the next appointment,** at the first start and on the Flares page. It is general information and does not depend on what you record.
- **Flares confirmed by histology, or by ultrasound or MRI,** can be recorded as such.
- **A button for yesterday when recording a bowel movement.** The chosen Bristol type is easier to see, and there is more time to add blood or mucus.
- **Enter a value by hand or restore a backup** right from the empty lab list.
- **Undo** after deleting a lab value and after ending a flare.
- **“Recently deleted” on the Reports tab,** not only in the settings.
- **An optional week for the first dose after the induction** of a medication.
- **The German S3 guideline on ulcerative colitis** is among the sources for iron.

### Changed

- **Observations are worded as observations.** Body values are “higher than usual” or “lower than usual”, lab values are above or below the reference range, and times with raised inflammation values are called that. A short note says that this is no diagnosis, and no all-clear if nothing is notable.
- **Iron values are shown side by side,** with a mark beyond a limit and no longer with a conclusion. Other units are converted.
- **No judgement where the targets do not fit.** After removal of part of the bowel, with a stoma or pouch, or if it is unclear whether it is Crohn’s disease or ulcerative colitis, the treatment target only shows the numbers.
- **Longer-term changes use a new method.** It finds clear changes more often and also reports gradual ones.
- **Far fewer chance findings** in the links between lab values and in the long-term trends.
- **Pulse, HRV, steps and bowel movements are mentioned only for shifts over several weeks.** The comparison of body data with the weeks before is shown as numbers, without an arrow.
- **Lab values by therapy show median and range only,** no calculated effect.
- **A high calprotectin or CRP, or a low haemoglobin or albumin, stays visible** for up to a year if no newer value follows. A value that is back within its range is no longer listed.
- **The time between two raised calprotectin or CRP values is left out of what is usual for you,** so that a slow rise does not become the baseline.
- **The weight hint also covers a loss of more than 10 % over more than 6 months.** An intended weight loss is no longer shown in red anywhere, and a slip in the first entry no longer causes a hint.
- **Days since the last blood** also shows on how many days something was recorded. In the week overview, a week with blood on one day is highlighted.
- **The PDF summary is easier to read.** It has column headings on every page, current medications first, and shows a change of laboratory for calprotectin and the direction of marked values where it is known. It is no longer stored among the reports: share it or save it after creating it.
- **Backup asks less and explains more.** The password can be shown while typing, messages say what is wrong with it, Health Connect asks once instead of twice, and the language is restored with the settings.
- **Android asks for the notification permission only after you tap “Allow”,** no longer when Tracking is first opened.
- **A new flare starts as ongoing,** and the form says what is missing before it can be saved.
- **The chosen period in History is marked,** with its dates above the charts.
- **The bowel movement widget confirms only with “Entry saved”** while the app lock is on.
- **A newer encryption library** for protected PDFs (Bouncy Castle 1.87).

### Fixed

- **A number that was probably misread is no longer taken over without asking.** It is shown with a suggestion and has to be confirmed. So do numbers with a space, and a mark that contradicts the reference range.
- **Tables with several dates use the newest column.** If a table is not understood, its values are locked until you check them.
- **The date of birth is never proposed as the date of a report.** More English test names are recognised, mmol/mol and mEq/L are handled correctly, and questions about uncertain tests are clearer.
- **Days with only a bowel movement no longer count as pain-free** if no symptoms are being recorded. Assumed days are named.
- **Recently deleted reports travel with their files in a backup,** and a failure in medications no longer discards the lab values.
- **Restoring a large backup needs less memory.**
- **An interrupted CSV copy is recognised and completed.**
- **Several values from the same day count as one** for the trend arrow in the lab list, as in the details.
- **Lab matrix:** “<50” with a limit of 50 is green, “>50” is marked as too high, normal values stay green unless they are close to a limit, and no column is cut off at the newest dates.
- **Far-off lab values are highlighted only if the details say the same.** Values below 0.1 can be told apart in the history.
- **Baseline and trend use only the current lab for every value,** unless you chose to ignore lab changes.
- **A share of days can no longer change by more than 100 %.**
- **TalkBack reads the statistics of a lab value one entry at a time,** and charts also say when the lowest and highest values were, the reference range and the course of the values.
- **Week overview, chart titles, language selection and the bottom bar are no longer cut off** with a large font.
- **A tap beside the window no longer discards** what you entered for a bowel movement.
- **Categories of lab values are translated** in English.

### Removed

- **A statement about calprotectin** among the sources that could not be checked.

## [1.5] — 2026-12-27

- Accessibility: charts, tables and lists can be used with TalkBack; larger touch areas, headings to jump between
- Hint after weight loss of more than 5 % within 6 months, with a source; mark it as intended or unintended, also shown in the PDF summary
- Links between lab values: now a page of its own below the lab matrix, first in words, figures on request
- Numbers on coloured cells are easier to read

## [1.4] — 2026-12-26

- Blood and mucus can also be recorded as symptoms, without a bowel movement; both ways count the same
- Symptoms next to the treatment target for Crohn’s disease or ulcerative colitis
- New in History: weight, woken at night, strong urge, not in time
- Days since the last blood
- Strongest symptom per day instead of a sum
- Removed: LF/HF, SDNN and mean Bristol as trends

## [1.3] — 2026-12-26

- Import reads screenshots of the NHS App, Patients Know Best, HealtheLife and MyChart
- Labcorp and Quest reports: test names and percentages are recognised
- More English test names, e.g. “Serum ferritin level”
- Entries in an open form are kept if Android closes the app in the background
- German: decimal comma throughout
- History: medication strips are no longer hidden by the title

## [1.2] — 2026-12-26

- English: test names are shown in English (UK spelling), dates with the day first
- Search finds the German and the English name
- Import reads English-language lab reports: names, units and dates; whatever is not certain has to be confirmed
- “1,250” on an English report is no longer read as 1.25 without asking
- Calcium in mg/dl is converted
- Photos of reports need less memory; if text recognition fails, the app now says so

## [1.1] — 2026-12-25

- Changed or deleted lab values show up at once, also in chart and statistics
- Range slider: no more accidental changes while scrolling, thumbs at the screen edge can be dragged
- Entered values are kept when you tap beside the window
- Fewer steps after saving a value, date picker when editing
- English: remaining German texts translated
- Tabs readable with large font and on narrow phones
- Older body data that appears in Health Connect later is now picked up

## [1.0] — 2026-12-25

First release.

[1.10]: https://github.com/ibd-tools/ibd-health/releases/tag/v1.10
[1.9]: https://github.com/ibd-tools/ibd-health/releases/tag/v1.9
[1.8]: https://github.com/ibd-tools/ibd-health/releases/tag/v1.8
[1.7]: https://github.com/ibd-tools/ibd-health/releases/tag/v1.7
[1.6]: https://github.com/ibd-tools/ibd-health/releases/tag/v1.6
[1.5]: https://github.com/ibd-tools/ibd-health/releases/tag/v1.5
[1.4]: https://github.com/ibd-tools/ibd-health/releases/tag/v1.4
[1.3]: https://github.com/ibd-tools/ibd-health/releases/tag/v1.3
[1.2]: https://github.com/ibd-tools/ibd-health/releases/tag/v1.2
[1.1]: https://github.com/ibd-tools/ibd-health/releases/tag/v1.1
[1.0]: https://github.com/ibd-tools/ibd-health/releases/tag/v1.0
