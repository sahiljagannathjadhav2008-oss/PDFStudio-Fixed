package com.sahiljadhav.pdfstudio.ui.tool

import androidx.annotation.DrawableRes
import com.sahiljadhav.pdfstudio.R

enum class ToolGroup(val title: String) {
    ORGANIZE("ORGANIZE PDF"), OPTIMIZE("OPTIMIZE PDF"), TO_PDF("CONVERT TO PDF"), FROM_PDF("CONVERT FROM PDF"), EDIT("EDIT PDF"),
}

/** What the tool reads. */
enum class InputKind(val mimeTypes: Array<String>, val multi: Boolean = false) {
    PDF(arrayOf("application/pdf")),
    PDF_MULTI(arrayOf("application/pdf"), true),
    IMAGES(arrayOf("image/*"), true),
    WORD(arrayOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/msword", "application/octet-stream")),
    POWERPOINT(arrayOf("application/vnd.openxmlformats-officedocument.presentationml.presentation", "application/vnd.ms-powerpoint", "application/octet-stream")),
    EXCEL(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.ms-excel", "application/octet-stream")),
    HTML(arrayOf("text/html", "application/xhtml+xml")),
}

/** Every tool listed here is implemented; the home screen shows exactly this list. */
enum class Tool(
    val id: String,
    val title: String,
    val subtitle: String,
    @DrawableRes val icon: Int,
    val group: ToolGroup,
    val input: InputKind = InputKind.PDF,
    val actionLabel: String = "Start",
) {
    MERGE("merge", "Merge PDF", "Combine several PDFs into one", R.drawable.ic_merge, ToolGroup.ORGANIZE, InputKind.PDF_MULTI),
    SPLIT("split", "Split PDF", "By ranges, every page or every N pages", R.drawable.ic_split, ToolGroup.ORGANIZE),
    REMOVE_PAGES("remove", "Remove Pages", "Delete the pages you don't need", R.drawable.ic_remove, ToolGroup.ORGANIZE),
    EXTRACT_PAGES("extract", "Extract Pages", "Save selected pages as a new PDF", R.drawable.ic_extract, ToolGroup.ORGANIZE),
    ORGANIZE("organize", "Organize PDF", "Reorder, rotate, duplicate and delete pages", R.drawable.ic_organize, ToolGroup.ORGANIZE),
    SCAN("scan", "Scan to PDF", "Camera or photos to a clean PDF", R.drawable.ic_scan, ToolGroup.ORGANIZE, InputKind.IMAGES),

    COMPRESS("compress", "Compress PDF", "Smaller file, text stays text", R.drawable.ic_compress, ToolGroup.OPTIMIZE, actionLabel = "Compress"),
    REPAIR("repair", "Repair PDF", "Rebuild damaged structure", R.drawable.ic_repair, ToolGroup.OPTIMIZE, actionLabel = "Check"),
    DOCTOR("doctor", "PDF Doctor", "Fonts, Unicode and compatibility", R.drawable.ic_doctor, ToolGroup.OPTIMIZE, actionLabel = "Check"),
    OCR("ocr", "OCR PDF", "Make scans searchable (Hindi, Marathi, English)", R.drawable.ic_ocr, ToolGroup.OPTIMIZE, actionLabel = "Recognise text"),

    JPG_TO_PDF("jpg2pdf", "JPG to PDF", "Photos and images to a PDF", R.drawable.ic_image, ToolGroup.TO_PDF, InputKind.IMAGES, "Create PDF"),
    WORD_TO_PDF("word2pdf", "Word to PDF", "DOCX documents", R.drawable.ic_word, ToolGroup.TO_PDF, InputKind.WORD, "Convert"),
    PPT_TO_PDF("ppt2pdf", "PowerPoint to PDF", "PPTX slides", R.drawable.ic_ppt, ToolGroup.TO_PDF, InputKind.POWERPOINT, "Convert"),
    EXCEL_TO_PDF("xls2pdf", "Excel to PDF", "XLSX workbooks", R.drawable.ic_excel, ToolGroup.TO_PDF, InputKind.EXCEL, "Convert"),
    HTML_TO_PDF("html2pdf", "HTML to PDF", "Offline web pages", R.drawable.ic_html, ToolGroup.TO_PDF, InputKind.HTML, "Convert"),

    PDF_TO_JPG("pdf2jpg", "PDF to JPG", "Pages as JPG or PNG images", R.drawable.ic_image, ToolGroup.FROM_PDF, actionLabel = "Convert"),
    PDF_TO_WORD("pdf2word", "PDF to Word", "Editable DOCX", R.drawable.ic_word, ToolGroup.FROM_PDF, actionLabel = "Convert"),
    PDF_TO_PPT("pdf2ppt", "PDF to PowerPoint", "Slides from pages", R.drawable.ic_ppt, ToolGroup.FROM_PDF, actionLabel = "Convert"),
    PDF_TO_EXCEL("pdf2xls", "PDF to Excel", "Tables to XLSX", R.drawable.ic_excel, ToolGroup.FROM_PDF, actionLabel = "Convert"),
    PDF_TO_PDFA("pdfa", "PDF to PDF/A", "Archival PDF/A-1b or 2b", R.drawable.ic_pdfa, ToolGroup.FROM_PDF, actionLabel = "Convert"),

    ROTATE("rotate", "Rotate PDF", "Rotate selected or all pages", R.drawable.ic_rotate_right, ToolGroup.EDIT),
    PAGE_NUMBERS("pagenumbers", "Page Numbers", "Position, prefix, start, fonts", R.drawable.ic_pagenum, ToolGroup.EDIT, actionLabel = "Add numbers"),
    WATERMARK("watermark", "Watermark", "Text or image, any pages", R.drawable.ic_watermark, ToolGroup.EDIT, actionLabel = "Add watermark"),
    CROP("crop", "Crop PDF", "Visual crop for any pages", R.drawable.ic_crop, ToolGroup.EDIT, actionLabel = "Crop"),
    EDIT_PDF("edit", "Edit PDF", "Text, images, markup, shapes, redaction", R.drawable.ic_edit, ToolGroup.EDIT, actionLabel = "Apply edits"),
    FORMS("forms", "PDF Forms", "Fill and flatten form fields", R.drawable.ic_forms, ToolGroup.EDIT, actionLabel = "Fill form"),
    ;

    val usesPageGrid: Boolean get() = this == REMOVE_PAGES || this == EXTRACT_PAGES || this == ORGANIZE || this == ROTATE
    val multiFile: Boolean get() = input.multi
    val isOfficeToPdf: Boolean get() = this == WORD_TO_PDF || this == PPT_TO_PDF || this == EXCEL_TO_PDF || this == HTML_TO_PDF
    val needsPdfPreparation: Boolean get() = input == InputKind.PDF || input == InputKind.PDF_MULTI

    companion object {
        fun fromId(id: String?): Tool = entries.firstOrNull { it.id == id } ?: MERGE
    }
}
