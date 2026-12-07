package com.sahiljadhav.pdfstudio.engine.core

import java.io.FileNotFoundException
import java.io.IOException

/** Thrown when a PDF needs a password. [wrongPassword] is true when one was supplied but rejected. */
class PdfPasswordException(val wrongPassword: Boolean) :
    IOException(if (wrongPassword) "Wrong PDF password" else "PDF password required")

class OutputValidationException(val problems: List<String>) :
    IOException("Output validation failed: " + problems.joinToString("; "))

/** A failure whose [message] is already written for the user (shown as is). Use for engine/platform problems that are not file-access problems. */
class UserFacingException(message: String, cause: Throwable? = null) : IOException(message, cause)

data class UserMessage(val title: String, val message: String, val technical: String)

/** Converts technical failures into text a normal user can act on. Technical text is for logs only. */
object ErrorMapper {
    fun map(t: Throwable): UserMessage {
        val tech = t.javaClass.simpleName + ": " + (t.message ?: "")
        val low = (t.message ?: "").lowercase()
        return when {
            t is PdfPasswordException -> UserMessage(
                "Password needed",
                if (t.wrongPassword) "That password is not correct." else "This PDF is password-protected.",
                tech,
            )
            t is UserFacingException -> UserMessage("Could not complete", t.message ?: "The operation could not be completed.", tech + (t.cause?.let { " / cause: " + it.javaClass.simpleName + ": " + it.message } ?: ""))
            t is OutputValidationException -> UserMessage(
                "Result could not be verified",
                "The new PDF was created but failed the safety check, so it was discarded instead of being " +
                    "reported as a success. Your original files are untouched.",
                tech,
            )
            t is OutOfMemoryError -> UserMessage(
                "Not enough memory",
                "This file is too demanding for the memory currently available. Close other apps and try again, " +
                    "or process fewer pages at a time.",
                tech,
            )
            t is FileNotFoundException || t is SecurityException -> UserMessage(
                "File not accessible",
                "The file could not be opened. It may have been moved or deleted, or access was revoked. " +
                    "Please select it again.",
                tech,
            )
            low.contains("no space left") || low.contains("enospc") -> UserMessage(
                "Storage is full",
                "There is not enough free storage to finish. Free some space and try again.",
                tech,
            )
            looksDamaged(low) -> UserMessage(
                "This PDF looks damaged",
                "The document appears to contain damaged internal objects, so it could not be processed safely. " +
                    "A dedicated repair tool is planned for a later release.",
                tech,
            )
            else -> UserMessage(
                "Something went wrong",
                "The operation could not be completed. Your original files are untouched.",
                tech,
            )
        }
    }

    private fun looksDamaged(low: String): Boolean = listOf(
        "header doesn't contain version", "missing root object", "xref", "cosstream has been closed",
        "expected", "premature end", "unknown dir object", "trailer", "page tree", "object stream",
    ).any { low.contains(it) }
}
