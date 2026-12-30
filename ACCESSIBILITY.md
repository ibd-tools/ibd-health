# Accessibility

IBD Health should be usable by everyone who needs it, including with a screen reader or large text. A barrier counts as a bug.

This page describes version 1.10 (December 2026). The app has been checked by its developers, but not by an outside body, and nobody who uses a screen reader every day has tested it for us yet. We do not claim conformance with a standard such as WCAG.

## What we aim for

- **One stop per statement.** With a screen reader, every swipe moves to the next stop. What makes one statement, such as name, value, date and trend, is read in one go. A button with a function of its own stays a stop of its own, and long explanations are not packed into the same block.
- **The important part first,** so that you can move on before the statistics are read.
- **Nothing by colour, dragging or long press alone.** There is also a word or an action for it.
- **Ways to jump:** titles are marked as headings.

## What works

- **Lab values**: name, value, date, reference range and trend are one sentence. Values outside the reference range are called that in words.
- **Tables**: the lab matrix, the weekly overview and the heatmaps are read row by row instead of cell by cell.
- **Charts**: most are read as a sentence, many with the period, the last, lowest and highest value and the course (rising, falling, about level).
  Many time charts, and the period of a lab chart, can be moved and zoomed with TalkBack actions.
- **Headings**: the titles of all screens and most sections.
- **Buttons** that occur several times say what they act on, for example “Restore: CRP”.
- **Error messages** in forms are read out when they appear.
- **Entries** can be deleted with a TalkBack action instead of a long press.
- **Large text**: text follows the font size set in Android.

## What is still open

- **Tests by people who rely on it.** Testing on a real phone is not finished. Other screen readers, Switch Access and Voice Access have not been tested.
- In the chart “Over time” in Body Energy the TalkBack actions for moving and zooming have not been tried yet.
- Titles of dialogs are not marked as headings. Android knows only “heading” or “not a heading”, so there are no levels.
- The scatter plot of the HRV measurement is only named, its content is not described.
- Labels in charts and heatmaps are small, and long names are cut off in some places.
- Not every tappable area measures 48 × 48 dp. The seven Bristol types stand in one row and are about 39 dp wide on a common phone, at full height.
- With the colours of your wallpaper (Material You), contrast depends on the palette Android picks.

## How it is checked

| Check | What it covers | When |
|:--|:--|:--|
| `A11yGuardsTest` | Every title bar is a heading, icon buttons have a name | Every build, also in CI |
| Android Lint | Android’s own rules, some of them on accessibility | Every build in CI |
| Rules of Google’s Accessibility Scanner ([ATF](https://github.com/google/Accessibility-Test-Framework-for-Android)) | Names, touch areas, contrast, duplicate names | By hand for 1.8, on 22 screens in an emulator |
| Count of the stops | How many swipes a screen takes. Weekly overview: 141 before, 26 now; lab matrix: 71 before, 23 now | By hand for 1.8, on the same screens |
| TalkBack | What is really spoken | By hand for 1.8 in an emulator: parts of the lab list, the weekly overview, Body Energy and a form; for 1.9 the new chart in Body Energy, for 1.10 the card “Last checked”, the details of a bowel movement and the question for shared files, all in German |
| Largest font size | Whether text is cut off or squeezed | By hand in an emulator: Body Energy for 1.9; the card “Last checked”, the details of a bowel movement and the question for shared files for 1.10 |

The checks by hand use invented data. An automatic check finds missing names, but not whether a text makes sense.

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
- Pure decoration, or a drawing whose content is already in the text next to it, gets `unspoken`.
- Check changes to the interface with TalkBack and with the largest font size.
