# Accessibility

IBD Health should be usable by everyone who needs it, including with a screen reader or large text. A barrier counts as a bug.

This page describes the current state. The app has not been audited, and we do not claim conformance with a standard such as WCAG.

## What the app does

- **Screen reader**: most charts are read out as a sentence, many with the period, the last, lowest and highest
  value and the course (rising, falling, about level); charts of lab values also with the reference range. Up to five values are read out one by one.
  Screen and section titles are marked as headings, so that you can jump between them.
- **One swipe per statement**: a lab value is read with its name, value, date, reference range and trend in one go, and a table row by row instead of cell by cell.
- **Buttons say what they act on**, for example “Restore: CRP”, and error messages are read out when they appear.
- **No gesture needed**: many time charts can be moved and zoomed with TalkBack actions, and entries can be deleted with one.
- **Not by colour alone**: for lab values outside the reference range, TalkBack also says so in words, and trend arrows are spoken as words.
- **Large text**: text follows the font size set in Android.
- **Touch areas**: tappable lines of text are being brought to a height of at least 48 dp.

## Known limits

- Some screens were checked with TalkBack in an emulator; testing on a real phone is not finished. Other screen readers, Switch Access and Voice Access have not been tested.
- Labels in charts and heatmaps are small, and long names are cut off in some places.
- The scatter plot of the HRV measurement is only named, its content is not described.
- With the colours of your wallpaper (Material You), contrast depends on the palette Android picks.

## Reporting a barrier

Use the [form](https://cryptpad.fr/form/#/2/form/view/pAFzFaCUOJTYHcCwZbym0ecpfMVgnX9UfKpLdZWIJmc/) (no account needed, not public; we cannot reply through it) or open an [issue](https://github.com/ibd-tools/ibd-health/issues) (public).
Helpful are the screen, what you wanted to do, the assistive technology or setting you use, and the app and Android version.
Please do not send real health data, and check screenshots before you attach them.

## For contributors

- Describe drawings with `drawingText` or `chartSummary`, and mark section titles with `asHeading`
  ([A11y.kt](app/src/main/java/io/github/ibd_tools/ibdhealth/A11y.kt)).
- What makes one statement is one stop: join it with `asOneBlock`. Buttons with a function of their own stay separate;
  if several look alike, name what they act on with `ButtonFor`. Error texts get `announced`.
- Give tappable lines of text `tapHeight` (48 dp).
- Whatever works only by long press, dragging or colour also needs an accessibility action or a word.
- Check changes to the interface with TalkBack and with the largest font size.
