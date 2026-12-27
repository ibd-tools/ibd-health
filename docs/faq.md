# FAQ

**Does the app send data anywhere?**
No. It has no network permission, so Android does not let it. See the [security model](security-model.md).

**Do I need an account?**
No.

**Can I use it without Health Connect?**
The diary, medications, reminders, reports and HRV measurement work without it. The list and charts of lab values need Health
Connect with support for medical records, because the values are stored there.

**Which lab reports can be read?**
Mostly German-language ones with a table of name, value, unit and reference range. English-language reports work since version 1.2,
with more rows to confirm, and screenshots of some patient portals since version 1.3 (see the
[user guide](user-guide.md#importing-lab-reports)). Handwriting is not supported.

**Why does the app ask about a row it could have guessed?**
A wrong value that nobody notices is worse than one more tap. The app never changes a value or assigns an uncertain name on its own.

**Why is a German name stored although the app is in English?**
The built-in names are German internally and only translated for display. Backups and Health Connect therefore stay the same when you
switch the language. Another app that reads Health Connect may show the German name.

**I forgot the backup password. What now?**
The backup cannot be opened, by anyone. As long as the app is still installed, make a new backup with a new password.

**How do I move to a new phone?**
Export a backup on the old phone, copy the file, install the app on the new one and import it there. Then choose the folder and the
automatic backup again.

**Is it on Google Play or F-Droid?**
Not on Google Play and not in the main F-Droid catalogue. F-Droid clients can use [our own repository](../README.md#install).
A submission to the main catalogue is planned; whether the bundled LOINC table is accepted there is still open.

**Does it work on an iPhone?**
No.

**Can the app replace a check-up?**
No. It is not a medical device. Statistics and markings can be wrong.

Your question is missing? Use the [form](https://cryptpad.fr/form/#/2/form/view/pAFzFaCUOJTYHcCwZbym0ecpfMVgnX9UfKpLdZWIJmc/).
