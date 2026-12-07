# ARCHITECTURE

Two Gradle modules, enforced boundary (the engine has no Compose dependency):

```
:engine (Android library, no UI)                       :app (Jetpack Compose)
  api/       contracts (parser, writer, renderer,        ui/home, ui/tool (ToolViewModel, ScanViewModel, option panels,
             validator, image codec, module interfaces)         canvas editors), ui/about, ui/components, ui/theme
  core/      models, progress/cancel, errors, ranges
  pdfutil/   page geometry (viewer space), JPEG header,   ToolViewModel --calls--> PdfEngine facade
             image embedder, Unicode font fallback
  features/  Page ops, ImagesToPdf, Compress, Stamp (watermark/page numbers/crop), Doctor, OCR layer,
             Forms, Edit, PDF/A, PDF→Office, SourcePreparer
  doctor/    structure check, font analysis models, ToUnicode builder, catalog recovery
  convert/   layout extraction, table detection, DOCX/XLSX/PPTX writers
  office/    DOCX/XLSX/PPTX → printable HTML
  scan/      document detection, perspective warp, enhancement (pure Kotlin)
  impl/      PdfBox parser/writer/validator, AndroidPdfRenderingEngine
  platform/  Android-only: image codec, asset resources, Tesseract OCR, WebView HTML→PDF, PDF→images, factory, facade
  storage/   TempFileManager, DocumentImporter
```

* **Rendering abstraction:** `PdfRenderingEngine`/`RenderSession` (Android `PdfRenderer` today). A Pdfium engine replaces it in `PdfEngineFactory` only; UI/features use the interface.
* **Everything platform-specific is behind an interface** (`ImageCodec`, `FontProvider`, `PdfAResources`, `PageRasterizer`, `WordOcr`) so the PDF logic compiles and is tested on a desktop JVM unchanged.
* **Assembly model:** split/extract/remove/reorder/duplicate/insert are one `AssemblyJob` (list of `PageRef`) imported at object level; merge uses whole-document append; rotate edits `/Rotate` in place.
* **Viewer space:** watermark, page numbers, crop, edits, OCR layer and annotations are drawn/mapped through `PageGeometry.view(page)` so they are upright and correctly placed on any `/Rotate` and CropBox (verified by rendering).
* **PDF Doctor:** Detect → Diagnose → Repair → Validate. `RepairStrategy` is ordered and `RepairStrategyPolicy.fallbackAllowed()` only permits the fallback-font strategy after every preserving strategy failed for that font; the implemented repairs never inject a substitute font.
* **Validation:** every generated PDF is reopened by the parser (`PdfBoxValidator`: header, EOF, reopen, page count, page boxes, first-page render as a warning); Office outputs are checked as ZIP + well-formed XML; images are re-decoded. Failures delete outputs and report an error, never success.
* **Memory:** temp-file-backed PDFBox parsing, 64 KB streaming import, bounded thumbnail LRU, ≤2 concurrent renders, image decode caps.
* **Errors:** technical exceptions go to Logcat; users see `ErrorMapper` text.
