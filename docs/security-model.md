# Security model

What protects your data, and what does not. What the app reads and stores is listed in [PRIVACY.md](../PRIVACY.md).

## No network access

The app does not have Android's `INTERNET` permission, so the system does not let it open network connections. The
[manifest](../app/src/main/AndroidManifest.xml) also removes the permission if a library asks for it, and every build is checked for it
in [CI](../.github/workflows/ci.yml). You can check it yourself: `aapt2 dump permissions <apk>`.

Data leaves the app only when you share a file, save to a folder, copy text, or switch on the calendar. If another app uploads that
folder or calendar, your data goes there too.

## On the phone

| Data | Where | Protection |
|---|---|---|
| Lab values | Health Connect | Android's permissions; other apps you allow can read them |
| Diary, doses, reminders, stored reports, settings | Private storage of the app | Android keeps other apps out; the app adds no encryption of its own |
| CSV copies and scans of lab reports | The folder you choose | **None**, readable by every app with access to the folder |
| Backups | The folder you choose | Encrypted with your password |

Private storage is encrypted by Android together with the phone. How good that is depends on your screen lock. Android's own cloud
backup is switched off for the app.

## App lock

The lock asks for fingerprint, face or the device PIN on every return and hides the content in the app overview. It protects against
someone who picks up your unlocked phone. It is **not** encryption, anyone who knows the device PIN can open it, and widgets stay visible.
While the lock is on, reminders only say “Reminder”, without the text you entered, and the bowel movement widget confirms with “Entry
saved”. Its buttons for adding blood or mucus stay.

## Backups

Files are encrypted with AES-256-GCM. The key is derived from your password with PBKDF2-HMAC-SHA256, 600,000 iterations and
a random salt. Changed, missing or swapped parts are detected when importing.

- The strength depends on your password. Eight characters are the minimum, a longer one is better.
- **Without the password the backup cannot be opened.** There is no way to recover it.
- For the automatic backup the password is stored on the phone, encrypted with a key in the Android keystore. That key does not move to a
  new phone.
- The app still imports unencrypted backups from earlier versions, after a warning.

PDF summaries and shared files are not encrypted.

## Deleting

Deleted items can be restored for 30 days. After that their content is removed, and an ID and the time stay so that an old
backup does not bring them back. Files you saved elsewhere and older backups are not changed.

## What the app cannot protect against

- a compromised or rooted phone
- someone who knows your device PIN or your backup password
- apps you allow to read Health Connect or your folder
- an APK from another source: install only from the [releases page](https://github.com/ibd-tools/ibd-health/releases)

Found a weakness? See [SECURITY.md](../SECURITY.md).
