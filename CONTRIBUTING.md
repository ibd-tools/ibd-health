# Contributing

Bug reports, translations and patches are welcome. Please follow the [Code of Conduct](CODE_OF_CONDUCT.md).

## Never share health data

This repository is public, and its history cannot be erased. Please do not post real lab reports, measured values, names, photos or
screenshots with your own data, not even in tests. Use invented values only.

## Reporting a problem

Open an [issue](https://github.com/ibd-tools/ibd-health/issues), or use the [form](https://cryptpad.fr/form/#/2/form/view/pAFzFaCUOJTYHcCwZbym0ecpfMVgnX9UfKpLdZWIJmc/) if you do not want to write in public. Helpful are
the app version, the Android version, what you did and what happened.

## Changing code

1. For larger changes, open an issue first so that we can agree on the approach.
2. [Development](docs/development.md) explains how to build and where things are.
3. Run `./gradlew testDebugUnitTest lintDebug assembleRelease`. CI runs the same.
4. Open a pull request that does one thing, and describe what changes for the user.

Please keep to these rules:

- No network permission, no Google Play Services, no tracking, no proprietary libraries.
- The import never assigns or changes anything silently.
- Texts in English (British spelling) and German; code comments in English.
- Medical statements, thresholds and formulas need a source: authors, title, year and DOI or guideline number.
- Keep entries short: one tap where possible.
- Changes to the interface must work with a screen reader and large text, see [Accessibility](ACCESSIBILITY.md).

By contributing you agree that your work is published under the [AGPL-3.0-only](LICENSE).
