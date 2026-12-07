# PDF Studio — Offline PDF Toolkit

**Developer: Sahil Jadhav**

A native Android app (Kotlin, Jetpack Compose) with 26 PDF tools that run **entirely on the device**: no server, no account, no upload,
no ads, no analytics, **no Android permissions at all (not even INTERNET)**, no page/file/daily limits, no watermarks added by the app.
Original branding and UI.

> **Read `STATUS.md` first.** It separates *implemented*, *compile-verified*, *unit-tested* and *device-tested* for every feature.
> Nothing in this project has been run on an Android device, and the Android-specific code (UI, WebView, camera, Tesseract glue) has not
> been compiled yet; the first GitHub Actions run is the first real Android build. The PDF/document logic, however, has been executed
> by 114 tests on a desktop JVM (see `tools/jvm-verify`).

## Tools

| Section | Tools |
|---|---|
| Organize PDF | Merge · Split · Remove Pages · Extract Pages · Organize (drag reorder, rotate, duplicate, delete, insert) · Scan to PDF |
| Optimize PDF | Compress (3 levels) · Repair PDF · PDF Doctor · OCR (English, Hindi, Marathi) |
| Convert to PDF | JPG/Images · Word (DOCX) · PowerPoint (PPTX) · Excel (XLSX) · HTML |
| Convert from PDF | PDF → JPG/PNG · Word · PowerPoint · Excel · PDF/A (1b, 2b) |
| Edit PDF | Rotate · Page Numbers · Watermark (text/image) · Crop (visual) · Edit PDF (text, image, highlight/underline/strikeout, draw, shapes, whiteout, redaction) · PDF Forms (fill, flatten) |

Quality principles: PDF object-level manipulation (pages are never rasterized unless you ask for secure redaction or page-picture slides),
selectable text, embedded fonts and ToUnicode preserved, Devanagari treated as a first-class case, every output reopened and validated
before success is shown, large files handled with temp-file-backed parsing and bounded bitmaps, all work off the UI thread with progress and cancel.
Honest limits are documented in `STATUS.md` — notably legacy `.doc/.xls/.ppt` are not supported, Office→PDF is a high-quality but not
Microsoft-identical rendering, and PDF Doctor never replaces fonts blindly.

## Build (GitHub Actions only — no local toolchain, no Node/npm)

Push to GitHub. `.github/workflows/build.yml` validates the Gradle wrapper, sets up JDK 17 and Android SDK 35, then runs
`./gradlew lint`, `./gradlew test`, `./gradlew assembleRelease`, checks that the APK exists and contains **no INTERNET permission**, and uploads
`PDFStudio-release-apk` (plus test and lint reports).

Stack: Kotlin 2.0.21, AGP 8.8.2, Gradle 8.10.2, JDK 17, compileSdk/targetSdk 35, minSdk 26.
JitPack is used **at build time only** (Tesseract4Android); the app never touches the network.

Signing: add secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` for a stable key; otherwise CI signs with a throwaway key
(installable, but updates over an older install will not work).

## Documents

`STATUS.md` (verification status, limitations, risks) · `docs/DEVICE_TEST_CHECKLIST.md` (your consolidated test cycle) · `ARCHITECTURE.md` ·
`DEPENDENCIES.md` · `LICENSES.md` · `tools/jvm-verify/README.md` (how the desktop verification works)

## Privacy

Files stay on the device. Inputs are copied into a private cache workspace that is purged automatically (and from About → Clear temporary files);
results are written only where you choose to save or share them. No network permission, SDK analytics, ads or tracking.
