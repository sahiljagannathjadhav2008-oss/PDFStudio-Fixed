package com.sahiljadhav.pdfstudio.engine

import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Runs the shared PDF-logic tests inside Robolectric so PdfBox-Android resource loading is exercised on CI. */
@RunWith(RobolectricTestRunner::class)
class RobolectricPageOperationsTest : PageOperationsTest()
