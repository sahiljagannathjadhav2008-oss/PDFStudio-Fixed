# STATUS — final report (verification, limitations, risks)

Four separate statuses. "Yes" means it really happened in the authoring environment.

* **implemented** — code written and wired into the UI.
* **compile-verified** — compiled by a real compiler.
* **unit-tested** — tests written *and executed* with passing results.
* **device-tested** — run on an Android device. **Nothing is device-tested.**

## What "compile-verified" and "unit-tested" mean here (important)

The authoring sandbox cannot reach Maven Central, Google Maven or dl.google.com, so **no Android SDK, AGP, Compose or PdfBox-Android could be
downloaded, and `./gradlew` could not run** (attempt recorded: `UnknownHostException: services.gradle.org`). Therefore:

1. **Desktop-JVM verification (real, executed).** `tools/jvm-verify/verify.sh` copies the engine's platform-neutral code, renames the package
   `com.tom_roush.pdfbox` → `org.apache.pdfbox` (PdfBox-Android is a port of Apache PDFBox 2.0.x), compiles it with kotlinc 2.0.21 against
   **Apache PDFBox 2.0.29** (Ubuntu package) and runs **114 JUnit tests: all pass**. This compiles and executes the real PDF logic, but against
   PDFBox 2.0.29, not against PdfBox-Android 2.0.27.0 itself. API differences were checked against the PdfBox-Android sources for every signature used.
2. **Independent consumers (dev-time only, not shipped).** Apache PDFBox **Preflight** validated PDF/A-1b outputs (it found and drove two real fixes:
   an ICC v4 profile → replaced by a v2 profile; the CMYK detection bug). **LibreOffice 24.2** opened and rendered every generated DOCX/XLSX/PPTX.
   Fixtures for the Office→HTML converters were made by python-docx/openpyxl/python-pptx. PDFBox's AWT renderer was used for pixel-level checks
   (watermark/page-number/edit geometry on 0/90/180/270° pages, EXIF orientation, crop mapping, secure redaction).
3. **Not compiled at all:** everything that needs the Android SDK, Compose, WebView or Tesseract — `engine/.../platform/*`, `android/print/PdfPrintHelper`,
   all of `:app` (UI, view models), the Gradle build and the GitHub workflow. They were checked only by a syntax-level scan, a check that every project
   import and every `R.drawable` reference resolves, and XML validation. **Expect a few compile errors on the first CI run.** Paste the log back and they get fixed.

## Feature matrix

| Feature | implemented | compile-verified | unit-tested (executed) | device-tested | Notes |
|---|---|---|---|---|---|
| Merge / Split / Remove / Extract / Organize / Rotate (engine) | yes | desktop shim | **yes** (24) | no | Merge+Rotate keep bookmarks; subset operations drop bookmarks, form trees, internal links (counted in result notes) |
| Page-range parser, split planner, error mapper | yes | **yes** | **yes** | no | |
| JPG→PDF (engine) | yes | desktop shim | **yes** | no | JPEG embedded byte-for-byte; EXIF orientation verified by rendering all 8 cases |
| Image decoding on Android (`AndroidImageCodec`) | yes | no | no | no | |
| PDF→JPG/PNG | yes | no | no | no | Android PdfRenderer + Bitmap only |
| Compress | yes | desktop shim | **yes** | no | Real image downsampling/re-encoding, duplicate merging, stream deflate; no object streams (PDFBox 2.0 can't write them); skips masked/indexed/CMYK images |
| Watermark / Page numbers / Crop | yes | desktop shim | **yes** (text + pixel checks) | no | Devanagari via embedded Noto subset; crop uses CropBox |
| Scan: detect/warp/enhance (pure Kotlin) | yes | desktop shim | **yes** (synthetic photo) | no | Camera + gallery + corner editor UI untested |
| OCR text layer (invisible Unicode layer) | yes | desktop shim | **yes** (fake OCR words) | no | Tesseract integration (`TesseractWordOcr`) not compiled/run |
| PDF Repair + PDF Doctor | yes | desktop shim | **yes** (11 damage fixtures) | no | See limits below |
| Word/PPT/Excel → HTML (parsers) | yes | desktop shim | **yes** (independent fixtures) | no | |
| HTML → PDF printing (WebView) | yes | **no** | **no** | no | Highest device risk (`android.print` helper) |
| PDF→Word / Excel / PowerPoint | yes | desktop shim | **yes** + LibreOffice round trip | no | Not opened in Microsoft Office |
| PDF/A-1b, 2b | yes | desktop shim | **yes** (A-1b by Preflight; A-2b self-check only) | no | No veraPDF; see limits |
| Forms (detect/fill/flatten), Unicode values | yes | desktop shim | **yes** | no | XFA unsupported |
| Edit PDF (overlay), markup annotations, secure redaction | yes | desktop shim | **yes** (render checks) | no | Existing PDF text is not edited in place |
| UI, navigation, view models, theme, About, licenses | yes | **no** | tiny sanity test | no | |
| Gradle build, lint, release APK, GitHub Actions | yes (files) | **no** | no | no | CI also fails the build if INTERNET appears in the APK |

## Known limitations (also shown in the app where relevant)

* **Legacy binary Office files (.doc, .xls, .ppt) are not supported** (no permissively licensed offline engine suitable for Android); the app says so and asks for DOCX/XLSX/PPTX.
* **Office→PDF** is produced by laying the document out with the system text engine. Good for text, tables, pictures, lists, page size/margins, Devanagari shaping; not
  identical to Microsoft Office. Not rendered: charts, SmartArt, floating shapes/text boxes positioning, footnotes, fields (page numbers), repeated headers/footers (printed once),
  equations; Excel formulas show cached values; PPT animations/transitions/gradients.
* **PDF→Word/Excel/PowerPoint** work from real text/images: paragraphs, headings (font size), whitespace-aligned tables, images. Not reconstructed: vector art, multi-column flow,
  inline formatting inside a paragraph, merged cells. Scanned pages use OCR (errors possible).
* **PDF Doctor / compatibility repair.** Detects damaged structure, missing/embedded fonts, missing/broken ToUnicode, missing glyphs, missing resources, legacy Devanagari fonts and suspect Devanagari order.
  Repairs: xref/trailer/page-tree/catalog rebuild, partial stream recovery, ToUnicode rebuilt from an embedded TrueType CID font **when its cmap/post data exists** (PDFBox-style subset fonts often drop it —
  then the app says so and suggests OCR). It does **not** replace fonts: non-embedded fonts cannot be recovered offline, legacy-encoded Devanagari fonts (Kruti Dev etc.) cannot be converted, missing glyphs cannot be repaired.
* **PDF/A** refuses (instead of damaging): transparency for A-1b, CMYK colours, non-embeddable fonts. Non-embedded standard fonts are replaced by metric-compatible Liberation fonts (reported).
  Only Apache Preflight (PDF/A-1b rules) was used for validation; **A-2b conversions are not independently validated**, and nothing was checked with veraPDF.
* **OCR/Scan:** no live camera preview with edge overlay (the system camera app takes the photo; edges are detected afterwards and are adjustable). Detection works for a page on a contrasting background.
* **Devanagari testing:** the Devanagari fixtures are generated by PDFBox from Noto Sans Devanagari **without text shaping**. They prove Unicode text, embedded fonts and ToUnicode survive each operation; they do **not**
  prove that real-world shaped Marathi/Hindi PDFs render identically. Add real documents to `engine/src/test/resources/fixtures/real/` (picked up automatically by the operation tests) and use the device checklist.
* PDFBox 2.0 rewrites files without object streams, so some files grow on save. State is not restored after the app process is killed. R8/minify is off.
* APK size was not measured: expect roughly 30–40 MB (7.3 MB OCR models, 4.4 MB Liberation fonts for PDF/A, 0.24 MB Noto, Tesseract native libraries for 3 ABIs).

## Most likely first-CI problems (in order)

1. Kotlin/Compose API mismatches in `:app` and `platform/*` (never compiled).
2. `android.print.PdfPrintHelper` (package-private callback constructors) — may not compile/link on every SDK; the alternative is a custom layout engine.
3. Tesseract4Android API details / JitPack resolution; Robolectric loading PDFBox resources in the shared tests.
4. Lint errors (the build uses default lint settings).


## Bug-fix pass after device test round 1
See BUGFIX_REPORT.md for the per-symptom table. Desktop-JVM verification: 127 tests pass (tools/jvm-verify/verify.sh).
App-module and platform changes (save contract, OCR assets, WebView print hardening, Organize drag gesture, Edit text preview, error details panel)
are **code-reviewed only: not compiled, not device-tested**. Build with GitHub Actions and repeat the device tests.
