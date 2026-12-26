# Troubleshooting

## No lab values are shown

1. Open Health Connect and look under medical records. If there are no lab results, there is nothing to read yet. Import a report.
2. Check that IBD Health may read lab results. If access was denied twice, Android no longer shows the dialog; grant it in the
   Health Connect settings.
3. If the app says that this Health Connect version does not support medical records, install the pending system updates.

## A parameter is missing

It may be hidden (**Settings → Hidden parameters**), or a filter is active in the list.

## A lab report is not read correctly

- Use the original PDF instead of a photo if you have it.
- Take photos in good light, flat and straight, with the whole table in the picture.
- If a page is skipped as “not a lab report”, tap **Read as lab report anyway**.
- Wrong rows can be corrected or removed before saving.

If the table itself is misread, tap **Report not read correctly?**. The app shows the layout without names, numbers and results, which
you can check, copy and paste into the [form](https://cryptpad.fr/form/#/2/form/view/pAFzFaCUOJTYHcCwZbym0ecpfMVgnX9UfKpLdZWIJmc/).

## The date is empty or has to be confirmed

The app found no collection date, or only one that can be read in two ways, such as 03/04/2026. Enter it as DD.MM.YYYY.

## A value was not written to Health Connect

The message after saving names the reason. Usually the unit is not known, or write access is missing. The value is still in the CSV
file and in the app's database.

## Body data is missing

Allow the types of data in the **Body** tab. The watch or its app has to write to Health Connect; the app reads nothing from the watch
itself. Older data that appears later is picked up within a week.

## Reminders are late or do not appear

Reminders can arrive somewhat later than the time you set. Check that notifications are allowed and that the app is not restricted in
the battery settings.

## The automatic backup fails

If the folder cannot be written or the stored password cannot be read, switch the automatic backup off and on again. The
backup runs when the app is opened, not in the background.

## An update cannot be installed

Android refuses an APK with another signature than the installed one. Use the APK from the
[releases page](https://github.com/ibd-tools/ibd-health/releases). To change from a self-built version, export a backup, uninstall the
app, install the release and import the backup.
