package com.sahiljadhav.pdfstudio.ui.about

/** Runtime third-party components shipped inside the APK. Keep in sync with DEPENDENCIES.md / LICENSES.md. */
data class LibraryInfo(val name: String, val version: String, val license: String, val note: String, val licenseAsset: String = "apache-2.0.txt")

object LicenseData {
    const val APACHE_NOTICE =
        "Licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0). " +
            "Distributed on an \"AS IS\" basis, without warranties or conditions of any kind."

    val libraries = listOf(
        LibraryInfo(
            "PdfBox-Android", "2.0.27.0", "Apache License 2.0",
            "Android port of Apache PDFBox. Based on Apache PDFBox/FontBox (Copyright The Apache Software Foundation) and the " +
                "PaDaF project (Copyright 2010 Atos Worldline SAS). Includes the Adobe Glyph List and Zapf Dingbats Glyph List " +
                "(Copyright 1997-2010 Adobe Systems Incorporated) and the Unicode Script Property data (Copyright 2017 Unicode, Inc.). " +
                "Bundled external components keep their own terms: contributions to the original PDFBox/FontBox projects " +
                "(Copyright 2002-2007 www.pdfbox.org, BSD 3-clause), Adobe Font Metrics for the PDF core 14 fonts " +
                "(Adobe permissive notice) and Adobe CMaps for PDF fonts (Copyright 1990-2009 Adobe Systems Incorporated, BSD 3-clause). " +
                "Full texts are available below.",
            "pdfbox-android.txt",
        ),
        LibraryInfo(
            "Tesseract4Android (Tesseract OCR 5.5.1, Leptonica, libjpeg, libpng)", "4.9.0", "Apache License 2.0 (components: Apache-2.0, BSD-2-Clause, IJG, libpng licence)",
            "Android build of Tesseract OCR (Copyright Google and contributors) and Leptonica (Copyright Dan Bloomberg), with libjpeg (Independent JPEG Group) and libpng. Used for fully offline OCR.",
            "tesseract.txt",
        ),
        LibraryInfo(
            "Tesseract language data: English, Hindi, Marathi (tessdata_fast)", "tessdata_fast", "Apache License 2.0",
            "LSTM models from the tesseract-ocr/tessdata_fast project, bundled in the app so OCR works without internet.", "tessdata.txt",
        ),
        LibraryInfo(
            "Noto Sans Devanagari (font)", "notofonts", "SIL Open Font License 1.1",
            "Copyright 2022 The Noto Project Authors (https://github.com/notofonts/devanagari). Embedded (as a subset) when the app draws Devanagari text in watermarks, page numbers, edits, forms and OCR layers.", "noto-ofl.txt",
        ),
        LibraryInfo(
            "Liberation Sans / Serif / Mono (fonts)", "2.1.5", "SIL Open Font License 1.1",
            "Copyright Red Hat, Inc. / Google. Used only as metric-compatible substitutes when converting documents with non-embedded standard fonts to PDF/A.", "liberation.txt",
        ),
        LibraryInfo(
            "sRGB ICC v2 colour profile", "icc-profiles-free", "zlib/libpng licence",
            "From the Debian icc-profiles-free package (Kai-Uwe Behrmann, Marti Maria, Graeme Gill and others). Embedded as the output intent in PDF/A files.", "icc-profiles.txt",
        ),
        LibraryInfo("Kotlin standard library", "2.0.21", "Apache License 2.0", "Copyright JetBrains s.r.o. and Kotlin contributors."),
        LibraryInfo("kotlinx.coroutines", "1.9.0", "Apache License 2.0", "Copyright JetBrains s.r.o. and Kotlin contributors."),
        LibraryInfo("AndroidX Core KTX", "1.15.0", "Apache License 2.0", "Copyright The Android Open Source Project."),
        LibraryInfo("AndroidX Activity Compose", "1.9.3", "Apache License 2.0", "Copyright The Android Open Source Project."),
        LibraryInfo("AndroidX Lifecycle (ViewModel, runtime Compose)", "2.8.7", "Apache License 2.0", "Copyright The Android Open Source Project."),
        LibraryInfo("AndroidX Navigation Compose", "2.8.5", "Apache License 2.0", "Copyright The Android Open Source Project."),
        LibraryInfo("Jetpack Compose (BOM 2024.12.01: UI, Foundation, Material 3)", "BOM 2024.12.01", "Apache License 2.0", "Copyright The Android Open Source Project."),
    )
}
