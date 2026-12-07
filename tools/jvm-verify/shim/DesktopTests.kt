// Desktop stand-ins for the Robolectric*Test subclasses (those need the Android SDK). They run the same abstract suites on the plain JVM.
package com.sahiljadhav.pdfstudio.engine

class DesktopDoctorTest : DoctorTest()
class DesktopPageOperationsTest : PageOperationsTest()
class DesktopPdfAConversionTest : PdfAConversionTest()
class DesktopPdfToOfficeTest : PdfToOfficeTest()
class DesktopRound2Test : Round2Test()
class DesktopRound4FormsEditTest : Round4FormsEditTest()
class DesktopScanOcrTest : ScanOcrTest()
class DesktopConvertFidelityTest : ConvertFidelityTest()
