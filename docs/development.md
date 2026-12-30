# Development

## Building

JDK 17 and Android SDK 36. The Gradle wrapper downloads the right version of Gradle and checks it:

```bash
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew testDebugUnitTest lintDebug assembleRelease
```

The release APK is unsigned. An update must be signed with the same key as the installed app; to switch to an APK with another
signature, export a backup, uninstall and import it again.

[CI](../.github/workflows/ci.yml) runs the same tasks and also checks that the APK has no network permission and no proprietary Google
libraries.

## Structure

One module, `app`, Kotlin and Jetpack Compose. Files ending in `Ui` hold screens; the logic is in files without Android dependencies, so
that it can be tested on the JVM.

| Area | Start reading at |
|---|---|
| Lab values from Health Connect | `Model.kt`, `HealthRepo.kt`, `HealthWriter.kt`, `FhirBuild.kt` |
| Reading lab reports | `BefundOcr.kt`, `PaddleOcr.kt`, `BefundParser.kt`, `LineParser.kt`; screens of patient portals: `PortalParser.kt` |
| Assigning names and units | `ParamMatcher.kt`, `EnglishTests.kt`, `RowCheck.kt`, `Ucum.kt`, `assets/mapping.csv` |
| Diary | `StoolCore.kt`, `StoolData.kt`, `StoolUi.kt` |
| Medications and doses | `TherapyUi.kt`, `DoseCore.kt`, `DoseUi.kt` |
| Statistics and insights | `Stats.kt`, `TrendChanges.kt`, `TrendsUi.kt` |
| Backup | `BackupCrypto.kt`, `BackupArchive.kt`, `FullBackup.kt` |
| Calculations from OpenVitals | package `tech.mmarca.healthcalculations` |

`Befund` is German for lab report. Built-in parameters have German names internally, and `ParamNames.kt` translates them for display. The
stored name must never change, because Health Connect entries, backups and packages depend on it.

## Rules for the import

- Never assign or change anything silently. In doubt the row is locked until the user confirms it.
- Every change needs tests with invented reports, for German and English ones. See `EnglishImportTest.kt`.

## Translating

English texts are in `app/src/main/res/values/`, German ones in `values-de/`. For a new language copy the files into `values-<code>/`, add the
language to `res/xml/locales_config.xml` and to `localeFilters` in `app/build.gradle.kts`, and extend `ParamNames.kt`. English uses
British spelling.

## Demo data and screenshots

`tools/demo_emulator.sh en` installs the debug app on a running emulator and fills it with invented data (`DemoData.kt`). It never touches a
connected phone. Screenshots must only show this data. Cut off the status bar (the top 66 px at 1080 x 2400).

## LOINC table

The table is already in the repository. To rebuild it, download LOINC 2.83 from https://loinc.org/downloads/ (free account), unpack it
and run `python3 tools/build_loinc_asset.py --loinc-dir /path/to/Loinc_2.83`.

The LOINC license restricts use and changes of the data, so it is not a free software license. Whether F-Droid accepts the bundled
table (possibly with the anti-feature `NonFreeAssets`) is open and has to be asked before submitting.
