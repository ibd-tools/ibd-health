<div align="center">

<img src="docs/icon.svg" width="112" height="112" alt="">

# IBD Health

Android app that brings lab results, a bowel movement diary and body data together and shows how they change over time.

[![CI](https://github.com/ibd-tools/ibd-health/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/ibd-tools/ibd-health/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/ibd-tools/ibd-health?label=release)](https://github.com/ibd-tools/ibd-health/releases/latest)
[![License: AGPL-3.0-only](https://img.shields.io/badge/license-AGPL--3.0--only-blue)](LICENSE)
[![Android 14+](https://img.shields.io/badge/Android-14%2B-3DDC84)](#requirements)

</div>

Everything is processed on the device: no network permission, no Google Play Services, no tracking.

## Screenshots

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_labs.png" width="24%" alt="List of lab values with trends">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2_calprotectin.png" width="24%" alt="Calprotectin over time with reference range, flare and therapy periods">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3_medications.png" width="24%" alt="Medications with rhythm and next dose">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4_lab_matrix.png" width="24%" alt="Lab matrix: values by date, coloured by reference range">
</p>

All values shown are invented.

## Features

- **Lab results** from Health Connect (medical records, FHIR): charts with reference ranges, therapy periods, statistics on trends and jumps, own sets of parameters.
- **Import of lab reports** from PDF, photo or the built-in scanner. Text recognition runs offline (PaddleOCR on ONNX Runtime). Every row is shown for review before it is saved. The import is designed for German-language reports.
- **Diary** for bowel movements (Bristol scale), symptoms and flares, with two home screen widgets.
- **Body data and HRV** from Health Connect, HRV measurement with a Polar H10 chest strap (the result can be written to Health Connect), estimated Body Energy curve.
- **Reports**: store doctor's letters, endoscopy, imaging and other documents, and create a PDF summary for a visit. Keep questions for the next visit and a short profile of the illness.
- **Medications and reminders**: record doses with one tap, with your own rhythm and an optional induction; reminders for doses and check-ups.
- **Own medications** next to those from Health Connect.
- **Encrypted backup**, by hand or automatically into a folder of your choice when the app is opened. **If you lose the password, the data in the backup is lost.**
- **App lock** (fingerprint, face or device PIN). Widgets stay visible.
- Deleted items can be restored for 30 days.
- User interface in English and German.

**IBD Health is not a medical device and does not replace medical advice.** Statistics and markings can be wrong or incomplete;
text recognition makes mistakes. Do not base decisions about diagnosis or therapy on the app.

See [PRIVACY.md](PRIVACY.md).

## Requirements

Android 14 or newer on a 64-bit ARM device (arm64). Lab results need a Health Connect version that supports medical records.

## Building

JDK 17, Android SDK 36 and Gradle 8.14.3 (there is no wrapper in the repository):

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
gradle testDebugUnitTest assembleRelease
```

The release APK is unsigned. An update must be signed with the same key as the installed app; to switch to an APK
with another signature you have to export a backup, uninstall and import it again.

The LOINC table is already in the repository. To rebuild it, download LOINC 2.83 from https://loinc.org/downloads/ (free
account), unpack it and run `python3 tools/build_loinc_asset.py --loinc-dir /path/to/Loinc_2.83`.

## Open questions

- The LOINC license restricts use and changes of the data, so it is not a free software license. Whether F-Droid
  accepts the bundled table (possibly with the anti-feature `NonFreeAssets`) is open and has to be asked before submitting.

## Questions and bugs

Use the [CryptPad form](https://cryptpad.fr/form/#/2/form/view/pAFzFaCUOJTYHcCwZbym0ecpfMVgnX9UfKpLdZWIJmc/) (German and English, no account needed). It is also linked in the app settings.
Please do not enter names, lab reports or measured values. We cannot reply through the form.

If the app does not read a report correctly, tap “Report not read correctly?” in the import. It shows the layout of the
report without names, numbers and results as text, which you can check, copy and paste into the form.

Please **never attach real lab reports**, photos or debug exports to an issue or the form.

## License

Copyright (C) 2026 ibd-tools. GNU Affero General Public License, version 3 only (`AGPL-3.0-only`), see [LICENSE](LICENSE).
There is no warranty. The app contains code from OpenVitals / health-calculations (AGPL-3.0).
Libraries, models and data (including LOINC) are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

This material contains content from LOINC (http://loinc.org). LOINC is copyright © Regenstrief Institute, Inc. and the
Logical Observation Identifiers Names and Codes (LOINC) Committee and is available at no cost under the license at
http://loinc.org/license. LOINC® is a registered United States trademark of Regenstrief Institute, Inc.
Full text: [LICENSES/LOINC-License-5.8.txt](LICENSES/LOINC-License-5.8.txt).
