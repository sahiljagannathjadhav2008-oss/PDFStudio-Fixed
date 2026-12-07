# Device test checklist (consolidated cycle)

Order matters: items marked **[RISK]** are the ones most likely to need a code fix because they depend on Android APIs that could not be run
in the authoring environment. Use real documents, including real Marathi/Hindi PDFs (not only synthetic ones).

1. **Install / launch.** Release APK installs, launches, home screen shows 5 sections / 26 tools, light/dark theme switch works, About shows "Developer: Sahil Jadhav".
2. **Round 1 tools** with a normal PDF, a password-protected PDF, mixed page sizes, a rotated page: Merge (reorder by drag), Split (ranges, every page, every N), Remove, Extract, Organize (drag, rotate, duplicate, delete, insert another PDF), Rotate. Open results in another viewer.
3. **Thumbnails/preview [RISK].** Scroll a 200+ page PDF: no crash/ANR, memory stays reasonable, zoomable preview works.
4. **JPG → PDF.** Several phone photos (portrait + landscape, EXIF-rotated), a PNG with transparency, a WebP. Check orientation, order, A4/Letter/original size.
5. **PDF → JPG/PNG [RISK].** 150 and 300 dpi, selected pages.
6. **Compress.** A scanned/photo PDF and a text PDF at each level; check sizes, selectable text, "already optimized" message.
7. **Watermark / Page numbers / Crop.** On a rotated-page PDF; Devanagari watermark text and Devanagari digits; crop frame dragging; check in two viewers.
8. **Edit PDF.** Text (Marathi + English), highlight, draw, shapes, whiteout, redaction (cover vs secure), undo; reopen elsewhere.
9. **Forms.** A real fillable form, Marathi value, flatten.
10. **Scan to PDF [RISK].** Camera capture (no CAMERA permission is declared; the system camera app is used), gallery import, edge detection on a page lying on a desk, manual corner drag, B&W filter, multi-page, reorder, PDF creation.
11. **OCR [RISK].** A scanned Marathi page, a Hindi page, an English page, a mixed page: language selection, searchable result, copy text. First run copies ~7 MB of language data.
12. **PDF Doctor / Repair.** A PDF you know looks different in two viewers; a truncated or damaged PDF; check the report text and the repaired file. Add real problem files to `engine/src/test/resources/fixtures/real/` afterwards.
13. **Word/PowerPoint/Excel/HTML → PDF [RISK — highest].** A DOCX with Marathi text, a table and an image; a PPTX; an XLSX with dates/numbers and a print area. This uses the WebView print pipeline through `android.print.PdfPrintHelper`; if it fails on your device, report the Android version and the on-screen message.
14. **PDF → Word/PowerPoint/Excel.** Text PDF with a table; scanned PDF (OCR path). Open outputs in Word/LibreOffice.
15. **PDF/A.** Convert a plain PDF to A-1b and A-2b; refused cases (transparency for A-1b) show a clear message. Validate the result with veraPDF if you have it.
16. **Cancel / errors.** Cancel mid-operation; a corrupt file; storage nearly full; permission-less operation (the manifest has no permissions).
17. **No network.** Airplane mode: everything above still works.
