# PDF Studio – bug-fix pass (device-test round 1)

Status labels: **desktop-tested** = ran in this session on a desktop JVM (PDFBox 2.0.29, LibreOffice, python-docx/openpyxl/python-pptx as independent checks).
**code-reviewed** = changed from reading the source; no Android SDK was available (Gradle/Maven/Google servers unreachable), so it is **not compiled and not device-tested**.

| # | Symptom (your device test) | Cause found | Fix | Status |
|---|---|---|---|---|
| 1 | PDF→Word/Excel/PPT came back as PDF | Save button always used `CreateDocument("application/pdf")`; the system provider can force `.pdf` onto DOCX/XLSX/PPTX bytes | `CreateTypedDocument` contract: each file saved with its real MIME type (ToolScreen, ScanScreen) | code-reviewed |
| 2 | OCR: "File not accessible" | `assets.openFd()` on compressed `.traineddata` → `FileNotFoundException` → mapped to that message | stream copy + atomic rename + update stamp; failures now give a specific message (`UserFacingException`) | code-reviewed |
| 3 | PDF→Excel lost leading zeros, % and ₹ | writer stored every number as General | `XlsxWriter.classify`: IDs with leading zeros/long digit strings stay text; `28.4%`→0.284 with `0.0%`; `₹ 12,500.00`→numeric with ₹ format; decimals/grouping kept; styles.xml generated | desktop-tested (+LibreOffice render) |
| 4 | PPT editable had no chart bars, table fills/borders, diagram boxes/lines | only text was extracted | `VectorExtractor` (content-stream interpreter: rects, lines, fills, thin rules, forms; curves skipped, rounded boxes approximated as rectangles) → PPTX shapes and connectors | desktop-tested (LibreOffice render) |
| 5 | PDF→Word/Excel tables not structured | whitespace-only detection | `RuledTables`: grid from drawn lines/rectangles with regularity pruning (rejects chart axes and box-and-arrow diagrams), then whitespace detection for the rest | desktop-tested |
| 6 | ₹ shown as black square | viewer font without U+20B9 | runs containing ₹ use Arial in DOCX/PPTX | desktop-tested (XML); glyph display in your viewer **not verified** |
| 7 | Word/PPT/HTML→PDF stuck at 40%, Excel "went wrong" | **not determined.** Hardened: parsing off main thread, 30 s load / 120 s print watchdogs, render-process-gone and load-error handlers, stage names in progress, failure text names the stage; print helper reports every error instead of hanging | code-reviewed. If it still fails, the failure panel now shows the exact reason ("Details: …") |
| 8 | Compress barely shrank a 6.5 MB file | images with a soft mask (transparent PNG) were silently skipped; no explanation | soft-masked images are compressed (mask kept); result notes list why images were left unchanged | desktop-tested (19.7→6.8 MB / 1.9 MB, transparency kept). Your exact file was not available – if it is something else the new note will say what |
| 9 | JPG→PDF "Original" bytes | engine already embeds JPEG byte-for-byte; could not reproduce | after writing, the PDF is re-read and each JPEG stream compared with its source; result says "Verified: all N JPEG image(s)…" | desktop-tested |
| 10 | Organize order ignored (4,2,5,1,3 stayed 1..5) | engine is correct (verified). UI: drag gesture sat outside the grid; the grid's scroll consumed the first move and cancelled the drag | own long-press-drag gesture in the Initial pointer pass, consumes moves so the grid does not scroll | engine desktop-tested; gesture code-reviewed |
| 11 | Edit PDF text position/overlap | added text was shown only as a 26 px square | true-size, true-position text preview (first baseline one font size below the tap, as the engine does) | code-reviewed |
| 12 | PDF/A "Something went wrong" | engine converts and passes Preflight on all my desktop fixtures (report, 5-page, photos; A-1b and A-2b). Device cause not determined | failure panel now shows technical details for every failure | desktop-tested (engine); device failure open |

Not addressed: Forms (not examined this pass).
Dev tooling: `tools/jvm-verify` now compiles all tests on a plain JVM (AWT-backed `android.graphics` stand-ins, desktop subclasses of the Robolectric suites). 127 tests pass there (114 original + 13 new).
Not done: gradlew clean/lint/test/assembleRelease, APK permission check, any device test.
