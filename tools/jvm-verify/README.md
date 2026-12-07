# Desktop-JVM verification

`./verify.sh [TestClass ...]` compiles the platform-neutral engine code and all shared tests against Apache PDFBox 2.0.x (package-renamed from PdfBox-Android) and runs them with JUnit.
Needs on the machine: `kotlinc` 2.0.x on PATH, and the Ubuntu packages `libpdfbox2-java libfontbox2-java junit4 libhamcrest-java libcommons-logging-java libactivation-java libjaxb-api-java`
(+ `libreoffice-*` for `OfficeRoundTripTest`). Files in `extra/` are desktop-only checks (AWT rendering, Apache Preflight, LibreOffice). It does **not** compile any Android code.
