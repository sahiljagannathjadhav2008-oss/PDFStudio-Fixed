# DEPENDENCIES

Every runtime dependency of Round 1, with the licence checked against the **project's own LICENSE file** (fetched from the
upstream repository on 2026-10-06; copies are in `docs/licenses/`). "Verified" below means exactly that. Maven artifact
*existence/resolution* of the exact versions could not be checked from the authoring environment (Maven Central / Google Maven
were not reachable) and is confirmed by the first CI `Resolve dependencies` step.

APK size impact has **not been measured** (no APK was built in the authoring environment). Check the CI artifact and update this
file; the only dependency expected to matter is PdfBox-Android (its bundled CMaps/AFM/glyph-list resources).

## Runtime (ships in the APK)

| Library | Version | Maven artifact | Purpose | Licence | Licence verified from | Why chosen | Android notes / limitations |
|---|---|---|---|---|---|---|---|
| PdfBox-Android | 2.0.27.0 | `com.tom-roush:pdfbox-android` | PDF parsing, object-level page import, merge, rotate, write, validation re-open | Apache-2.0 **plus** bundled external components (BSD-3 pdfbox.org contributions, Adobe AFM terms, Adobe CMaps BSD-3, Adobe/Unicode data per NOTICE) | `TomRoush/PdfBox-Android` `LICENSE.txt` + `NOTICE.txt` | Permissive, pure Java, works offline, no native code; real object-level manipulation (no rasterizing); temp-file-backed parsing | Port of PDFBox 2.0.x: no object-stream compression on save (files may grow), no incremental update path used yet, no PDF/A, no Devanagari shaping (it does not render). Needs `PDFBoxResourceLoader.init(context)` (done in `PdfEngineFactory`). Full licence + NOTICE text is shown in-app. |
| Kotlin stdlib | 2.0.21 (via Kotlin Gradle plugin) | `org.jetbrains.kotlin:kotlin-stdlib` | Language runtime | Apache-2.0 | `JetBrains/kotlin` `license/LICENSE.txt` | Required | – |
| kotlinx.coroutines (android) | 1.9.0 | `org.jetbrains.kotlinx:kotlinx-coroutines-android` | Background work, cancellation, semaphores | Apache-2.0 | `Kotlin/kotlinx.coroutines` `LICENSE.txt` | Standard | – |
| AndroidX Core KTX | 1.15.0 | `androidx.core:core-ktx` | FileProvider, WindowCompat | Apache-2.0 | `androidx/androidx` `LICENSE.txt` | Standard | – |
| AndroidX Activity Compose | 1.9.3 | `androidx.activity:activity-compose` | Edge-to-edge, SAF launchers, back handling | Apache-2.0 | same | Standard | – |
| AndroidX Lifecycle ViewModel/runtime Compose | 2.8.7 | `androidx.lifecycle:lifecycle-viewmodel-compose`, `…-runtime-compose` | State holders surviving rotation | Apache-2.0 | same | Standard | State is not restored after process death (Round 1). |
| AndroidX Navigation Compose | 2.8.5 | `androidx.navigation:navigation-compose` | Screen navigation | Apache-2.0 | same | Standard | – |
| Tesseract4Android (OCR) | 4.9.0 | `cz.adaptech.tesseract4android:tesseract4android` (JitPack, build-time only) | Offline OCR engine (Tesseract 5.5.1 + Leptonica, libjpeg, libpng as native libs) | Apache-2.0 (+ BSD-2-Clause, IJG, libpng licence for bundled natives) | `adaptech-cz/Tesseract4Android` `LICENSE` and README | Only maintained Android Tesseract build found that is permissively licensed, offline and exposes word boxes | Adds native libs (3 ABIs kept); not compiled/run in the authoring environment; accuracy varies on conjuncts/low-quality scans |
| Compose BOM → UI, Foundation, Material 3 | 2024.12.01 | `androidx.compose:compose-bom` (+ `ui`, `ui-graphics`, `foundation`, `material3`) | UI toolkit | Apache-2.0 | same | One UI technology used consistently (Compose) | – |

No networking library, analytics SDK, ad SDK, or crash reporter is included. The manifest declares **no permissions**; CI fails the
build if `android.permission.INTERNET` ever appears in the APK.

## Bundled data files (shipped as assets)

| File | Source / licence | Used for |
|---|---|---|
| `tessdata/eng,hin,mar.traineddata` (7.3 MB) | tesseract-ocr/tessdata_fast, Apache-2.0 (`LICENSE` fetched from the repo) | OCR |
| `fonts/NotoSansDevanagari-Regular.ttf` (0.24 MB) | notofonts/devanagari, SIL OFL 1.1 (`OFL.txt` shipped) | Unicode text in watermarks, page numbers, edits, forms, OCR layer |
| `pdfa/fonts/Liberation*.ttf` (12 files, 4.4 MB) | Liberation 2.1.5, SIL OFL 1.1 (Debian `fonts-liberation` copyright file shipped) | substitute fonts when converting to PDF/A |
| `pdfa/sRGB.icc` (6.9 KB, ICC v2.3) | Debian `icc-profiles-free`, zlib/libpng licence (copyright file shipped) | PDF/A output intent (the earlier colord profile was ICC v4 and rejected by Preflight) |

## Development-time tools (NOT shipped, not part of the APK)

Apache PDFBox 2.0.29 + FontBox + **Preflight** (Apache-2.0), JUnit 4.13.2, kotlinc 2.0.21, LibreOffice 24.2 (MPL-2.0), python-docx / openpyxl / python-pptx / Pillow (MIT/BSD-style) for generating
test fixtures. They live in `tools/jvm-verify` and `engine/src/test/resources/office`.

## Test-only (never shipped)

| Library | Version | Artifact | Licence | Verified from |
|---|---|---|---|---|
| JUnit | 4.13.2 | `junit:junit` | EPL-1.0 | `junit-team/junit4` `LICENSE-junit.txt` |
| Robolectric | 4.14.1 | `org.robolectric:robolectric` | MIT | `robolectric/robolectric` `LICENSE` |
| AndroidX Test Core | 1.6.1 | `androidx.test:core` | Apache-2.0 | `androidx/androidx` `LICENSE.txt` |
| kotlinx-coroutines-test | 1.9.0 | `org.jetbrains.kotlinx:kotlinx-coroutines-test` | Apache-2.0 | coroutines repo |
| Noto Sans Devanagari (font, test fixture) | from `notofonts` | file `engine/src/test/resources/fonts/NotoSansDevanagari-Regular.ttf` | SIL OFL 1.1 | `OFL.txt` shipped beside the font. Used only to generate Marathi/Hindi test PDFs; **not** bundled in the app. |

## Build tooling

Android Gradle Plugin 8.8.2, Gradle 8.10.2 (wrapper jar taken from the `gradle/gradle` v8.10.2 tag; CI also runs
`gradle/actions/wrapper-validation`), Kotlin 2.0.21 + Compose compiler plugin 2.0.21, JDK 17.

## Deliberately NOT used

* **iText** – AGPL/commercial dual licence; incompatible with a closed-source distribution without a commercial licence.
* Any Devanagari fallback font in the app – Round 1 never replaces fonts, so none is bundled (rule: don't bundle unnecessary fonts).

## Candidates for later rounds (not added, not evaluated beyond notes in the plan)

PDFium (rendering abstraction is ready), Tesseract (OCR), OpenCV (scan). Each must pass the same licence/size/offline review
before being added.
