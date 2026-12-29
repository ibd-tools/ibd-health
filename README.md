<div align="center">

<img src="docs/icon.svg" width="112" height="112" alt="">

# IBD Health

Android app that brings lab results, a bowel movement diary and body data together and shows how they change over time.

[![CI](https://github.com/ibd-tools/ibd-health/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/ibd-tools/ibd-health/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/ibd-tools/ibd-health?label=release)](https://github.com/ibd-tools/ibd-health/releases/latest)
[![License: AGPL-3.0-only](https://img.shields.io/badge/license-AGPL--3.0--only-blue)](LICENSE)
[![Android 14+](https://img.shields.io/badge/Android-14%2B-3DDC84)](#install)

[![Download the APK from GitHub](https://img.shields.io/badge/Download-APK-24292f?style=for-the-badge&logo=github)](https://github.com/ibd-tools/ibd-health/releases/latest)
[![Add to Obtainium](https://img.shields.io/badge/Add_to-Obtainium-6750a4?style=for-the-badge&logo=obtainium)](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/ibd-tools/ibd-health)
[![Add our repository to an F-Droid client](https://img.shields.io/badge/Add_our_repo_to-F--Droid-1976d2?style=for-the-badge&logo=fdroid)](https://fdroid.link/#https://ibd-tools.github.io/fdroid/repo?fingerprint=7115C36390DFF0DEDC5D27395BC1A62A4AB7719FCBB677F55C7A89AC8F50EC14)

</div>

Everything is processed on the device: no network permission, no Google Play Services, no tracking.

> [!IMPORTANT]
> **IBD Health is not a medical device and does not replace medical advice.** Statistics and markings can be wrong or
> incomplete, and text recognition makes mistakes. Do not base decisions about diagnosis or therapy on the app.

## Screenshots

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_labs.png" width="24%" alt="List of lab values with trends">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2_calprotectin.png" width="24%" alt="Calprotectin over time with reference range, flare and therapy periods">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3_medications.png" width="24%" alt="Medications with rhythm and next dose">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4_lab_matrix.png" width="24%" alt="Lab matrix: values by date, coloured by reference range">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5_bowel_movements.png" width="24%" alt="Bowel movements: one tap on the Bristol type, consistency over the months">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6_bowel_movement_details.png" width="24%" alt="Recording a bowel movement with details such as blood, mucus and urge">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7_symptoms.png" width="24%" alt="Symptoms, blood and mucus by month, with a flare marked">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/8_history.png" width="24%" alt="History: lab values, HRV and bowel movements on one time axis">
</p>

The screenshots use synthetic data.

## Why this app exists

I have IBD myself. For a long time I looked for an app to keep track of my lab results and symptoms, but something always
put me off: how it handled my data, or a subscription. So I started to build my own. I made it public in case it is useful to
other people with IBD.

What matters most to me is the long view: seeing how my values develop over the years, even when I change doctors. I also find
it much easier to take part in decisions about my treatment (shared decision making) when I have a good overview myself and
can describe how my symptoms have been.

This is very sensitive data. That is why the app has no internet access, and why there is no subscription: I believe patients
should be able to document their own medical history without paying a monthly fee for it, or paying with their medical data,
for example for personalised advertising.

## Features

**Lab results**

- **Charts** with reference ranges, therapy periods and flares, read from Health Connect (medical records, FHIR).
- **Statistics** on trends and jumps, a lab matrix, correlations and your own sets of parameters.
- **Import of lab reports** from PDF, photo or the built-in scanner. Text recognition runs offline (PaddleOCR on ONNX
  Runtime). Every row is shown for review before it is saved. The import is made for German-language reports;
  English-language reports are supported since 1.2, screenshots of some patient portals (NHS App, Patients Know Best,
  HealtheLife, MyChart) since 1.3, with more rows to confirm by hand.

**Tracking**

- **Diary** for bowel movements (Bristol scale), symptoms and flares, with two home screen widgets.
- **Medications**: record doses with one tap, with your own rhythm and an optional induction. Medications from Health
  Connect are shown too.
- **Reminders** for doses and check-ups, on request also in your calendar, without the name of the medication.

**Body data**

- **From Health Connect**: heart rate, HRV, oxygen saturation, steps, sleep, weight and an estimated Body Energy curve.
- **HRV measurement** with a Polar H10 chest strap. The result can be written to Health Connect.

**Doctor's visits**

- **Reports**: store doctor's letters, endoscopy, imaging and other documents, and search their text.
- **PDF summary** for a visit, questions for the next appointment and a short profile of the illness.

**Protection**

- **Encrypted backup**, by hand or automatically into a folder of your choice when the app is opened.
  **If you lose the password, the data in the backup is lost.**
- **App lock** with fingerprint, face or device PIN. Widgets stay visible.
- **Recently deleted**: deleted items can be restored for 30 days.

The user interface is available in English and German.

## Install

You need Android 14 or newer on a 64-bit ARM device (arm64). Lab results need a Health Connect version that supports medical
records.

| Source | How |
|---|---|
| GitHub | Download the APK from the [latest release](https://github.com/ibd-tools/ibd-health/releases/latest) and open it on the phone |
| [Obtainium](https://github.com/ImranR98/Obtainium) | Tap **Add app** and enter `https://github.com/ibd-tools/ibd-health`. Obtainium tells you about new versions and installs them |
| F-Droid client | In F-Droid or Droid-ify, add the repository `https://ibd-tools.github.io/fdroid/repo?fingerprint=7115C36390DFF0DEDC5D27395BC1A62A4AB7719FCBB677F55C7A89AC8F50EC14`, then search for IBD Health |
| Source code | See [Development](docs/development.md) |

The app has no network permission, so it cannot tell you about updates. New versions appear under
[Releases](https://github.com/ibd-tools/ibd-health/releases). Install them over the old version; your data stays.

Obtainium is a separate open-source app and not part of this project. It connects to GitHub to look for new versions; it has
no access to your data in IBD Health.

The F-Droid repository is run by this project, not by f-droid.org. It offers the latest versions, the same APKs as on GitHub, and
is hosted on GitHub Pages. You can switch between GitHub, Obtainium and the repository without uninstalling.

## Documentation

| | |
|---|---|
| [Getting started](docs/getting-started.md) | From installing to the first entry and the first lab report |
| [User guide](docs/user-guide.md) | What each tab does |
| [FAQ](docs/faq.md) | Short answers to common questions |
| [Troubleshooting](docs/troubleshooting.md) | When values are missing or a report is not read correctly |
| [Security model](docs/security-model.md) | What protects your data and what does not |
| [Privacy](PRIVACY.md) | What the app reads, writes and keeps (English and German) |
| [Accessibility](ACCESSIBILITY.md) | What works with a screen reader and large text, what is still open, and how it is checked |
| [Changelog](CHANGELOG.md) | What changed in each release |
| [Development](docs/development.md) | Building, tests, structure of the code, translating |

## How it works

Lab values and medications live in **Health Connect**, Android's own store for health data; the app reads them there and
writes only its own entries. Diary, doses, reminders and stored reports are kept in the **app's private storage**. A lab report
goes through text recognition, a parser that finds name, value, unit and reference range, and a table that assigns the
name to a parameter. Anything that is not certain waits for your confirmation.

## Questions and bugs

Use the [CryptPad form](https://cryptpad.fr/form/#/2/form/view/pAFzFaCUOJTYHcCwZbym0ecpfMVgnX9UfKpLdZWIJmc/) (German and English, no account needed). It is also linked in the app settings. We cannot reply
through the form. Issues on GitHub are welcome too, but they are public.

Please **never send real lab reports**, names, measured values, photos or debug exports. If the app does not read a report
correctly, tap “Report not read correctly?” in the import. It shows the layout of the report without names, numbers and
results as text, which you can check, copy and paste into the form.

## Contributing

Bug reports, translations and patches are welcome, see [CONTRIBUTING.md](CONTRIBUTING.md). To report a vulnerability, see
[SECURITY.md](SECURITY.md).

## License

Copyright (C) 2026 ibd-tools. GNU Affero General Public License, version 3 only (`AGPL-3.0-only`), see [LICENSE](LICENSE).
There is no warranty. The app contains code from OpenVitals / health-calculations (AGPL-3.0).
Libraries, models and data (including LOINC) are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

This material contains content from LOINC (http://loinc.org). LOINC is copyright © Regenstrief Institute, Inc. and the
Logical Observation Identifiers Names and Codes (LOINC) Committee and is available at no cost under the license at
http://loinc.org/license. LOINC® is a registered United States trademark of Regenstrief Institute, Inc.
Full text: [LICENSES/LOINC-License-5.8.txt](LICENSES/LOINC-License-5.8.txt).
