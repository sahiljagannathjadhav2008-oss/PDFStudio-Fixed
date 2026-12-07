package com.sahiljadhav.pdfstudio.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import java.io.File

/** What to save: the file name and its real MIME type (so the system never renames a .docx to .pdf). */
class SaveRequest(val fileName: String, val mimeType: String) {
    companion object { fun forFile(f: File) = SaveRequest(f.name, OutputSaver.mimeFor(f)) }
}

/** ACTION_CREATE_DOCUMENT with a per-file MIME type. ActivityResultContracts.CreateDocument fixes the MIME type at construction. */
class CreateTypedDocument : ActivityResultContract<SaveRequest, Uri?>() {
    override fun createIntent(context: Context, input: SaveRequest): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .setType(input.mimeType)
            .putExtra(Intent.EXTRA_TITLE, input.fileName)
            .addCategory(Intent.CATEGORY_OPENABLE)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
}
