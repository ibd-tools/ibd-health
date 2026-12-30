# User guide

The app has five tabs: **Labs**, **Body**, **Tracking**, **Insights** and **Reports**. The settings are at the top right. Which tab
opens first can be chosen there under **Start tab**.

## Labs

The list shows the newest value of each parameter with its trend. Search by name (English or German) or LOINC code, or filter for
a category or **Currently abnormal**.

- **Tap a parameter** for the chart with reference range, therapy periods and flares, statistics and all values.
- **Press and hold** to select several parameters. They can be shown together or hidden.
- **Packages** are sets of parameters, such as red blood count or liver. You can change them and add your own.
- **Add value** on the page of a parameter enters a single value by hand. **Enter a value by hand** above the list does the same for any parameter; **Recently deleted** is next to it.

### Importing lab reports

The app reads PDFs, photos and scans on the phone itself. After reading, every row is shown for review:

| Message | What to do |
|---|---|
| Known | Compare the value with the report |
| Unknown name, only unit and reference range match | Confirm if it is the same test |
| Ambiguous | Choose the right parameter |
| Not yet in your parameter list | Create a parameter or assign the row to an existing one |
| Unit is not known | Choose the unit printed on the report |
| Thousands separator or decimal point? | Compare with the report and choose |
| Is not a number and was probably misread | Compare with the report, then accept the suggestion or correct it |
| Contains a space | Check whether the digits belong together |
| Mark contradicts the value and the reference range | Compare the value, its decimal point and the mark with the report |
| Table with several dates | Compare the value and its date with the report |

From a table with several dates the app takes the newest column. If it does not understand the table, every value stays locked until you
have checked it.

German reports are recognised best. On English reports the app knows common test names in UK and US spelling. Dates such as
03/04/2026 can mean two different days, so the app leaves the date empty and you enter it.

Screenshots of patient portals can be imported too: NHS App, Patients Know Best, HealtheLife and MyChart. Take the result page
itself, not the graph. Patients Know Best shows no reference ranges, so more rows have to be confirmed. If the portal shows a
date without the year, enter the date yourself.

## Body

Heart rate, resting heart rate, HRV, oxygen saturation, steps, distance, calories, sleep and, if switched on in the settings, weight
from Health Connect. **Body Energy** is an estimated curve over the day, not a measurement. Below it, **Over time** shows the highest
and lowest value and the points used per day, week or month; by week and month, a band behind each line shows how much the days differ. The first calculation runs in the background and can take a while.

**HRV measurement** needs a Polar H10 chest strap. Put it on, sit or lie still and start the measurement. Only morning measurements
count towards the statistics.

## Tracking

Four pages, swipe sideways:

- **Bowel movements**: one tap on the Bristol type saves the entry. If you add details, choose the type first; nothing is preselected. Days without a bowel movement can be marked, so that they do not
  count as “not recorded”.
- **Symptoms** with an intensity from 1 to 3. You can add your own categories in the settings. Blood and mucus can be recorded here
  without a bowel movement, or ticked on the bowel movement. Both count the same, once per day.
- **Fatigue** has one value per day from 0 (none) to 4 (very severe). This is the app's own scale, not a validated questionnaire.
  Earlier entries from 1 to 3 are kept separately.
- **Daily check-in**: turn on **Ask about symptoms every day** under **Reminders** and choose a time. Before 12:00 it asks about the day
  before. Tap **Symptom-free**, or only what applies, then **Save**. Whatever stays blank counts as "not recorded". Blood or mucus
  recorded with a bowel movement is shown and can only be changed there. You can choose which symptoms appear straight away, and open
  the form at any time from the symptoms page.
- **Medications** with form, rhythm and an optional induction, if needed with its own week for the first dose after it. The app only calculates with what you enter and suggests no intervals.
  For tablets you can enter the date on which the dose changes; the app reminds you on that day.
- **Flares** with start, end, severity and type. Several types can apply at once, for example only endoscopy, histology or imaging.

Press and hold an entry to delete it. **Undo** brings it back.

Two **widgets** log a bowel movement from the home screen.

## Insights

- **Overview**: notable observations, longer-term changes and the days since the last blood. Single outliers in body data are left out on purpose. Weight: a hint appears
  after a loss of more than 5 % within 6 months; three weeks with a value are enough. Tap
  **Intended** or **Unintended**; the answer is saved and appears in the PDF summary. Choose Crohn’s
  disease or ulcerative colitis to see your symptoms of the last 7 days next to the treatment target, or **Unclear**.
  With **Unclear**, after removal of part of the bowel, or with a stoma or pouch, the numbers are shown without a judgement.
- **Last checked** in the overview lists the last calprotectin and CRP, the last endoscopy, histology, ultrasound and MRI among your reports, and the
  flares of the last 12 months, including those that began earlier. It shows only what is stored and does not judge it. Tap a line to open the value or report.
- **Longer-term changes** compares weekly values and names lasting, temporary and gradual changes. Changes that are small or only a few
  weeks old are often missed.
- **History**: lab, body and diary series on one time axis, including weight and what you ticked on bowel movements.
- **Weeks** and **Lab matrix** for looking more closely. At the end of the lab matrix, **Links between lab values** lists values that mostly move together; figures and matrix appear on request.

These are numerical observations by fixed rules of thumb, not a diagnosis, and no all-clear if nothing is notable. The methods and their sources are linked in the app.

## Reports

- Store doctor's letters, endoscopy, histology, ultrasound, MRI and other documents as PDF or photos. The app reads their text, so
  you can search it.
- **Add result (optional)** in the form of an endoscopy, ultrasound, MRI or histology report stores what the report says: an assessment
  such as remission or response, a score such as SES-CD or Mayo, or both. The app does not derive an assessment from a score.
- **Show history** appears when you choose endoscopy, histology, ultrasound or MRI above the list. It shows these examinations with the
  newest first, with the result you entered and the conclusion quoted from the report. Tap one to open the report.
- If the app recognises a score in the text, it offers it as a **suggestion** with the passage beside it. **Accept** enters it, **Reject**
  hides it for good. Compare it with the report first: words and numbers can be misread. If the app is not sure, for example with several
  values or an earlier finding, it suggests nothing, and you can enter the score yourself.
- You can also share a PDF or photo from another app, such as your mail, with this app. It asks whether to store the file as a report or to import lab values from it.
  Without access to Health Connect it goes to the reports.
- **Create summary for a visit** makes a PDF with the lab values, medications, flares and symptoms you choose. Share it or
  save it to a folder: the app does not keep it.
- **Questions for the next appointment** (common topics can be tapped), a **profile** of the illness and **reminders** are here as well.
- The **profile** also takes your date of birth, so that it is not suggested as the date of a report, and your **medical history**:
  operations such as resection, colectomy, pouch or stoma, and complications such as fistulas, strictures or acute severe colitis.

## Settings

Profile, app lock, backup, language, thresholds, hidden parameters, LOINC codes, and **Recently deleted**, where items can be restored for
30 days (also on the Labs and Reports tabs).
