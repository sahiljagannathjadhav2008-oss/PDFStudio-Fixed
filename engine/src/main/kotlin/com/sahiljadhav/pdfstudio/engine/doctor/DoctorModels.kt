package com.sahiljadhav.pdfstudio.engine.doctor

/**
 * PDF Doctor data model. Round 1 defines the shapes only (no analyzer implementation yet) so that
 * Round 3 can fill them in without reshaping the engine or UI.
 */
enum class Severity { OK, INFO, WARNING, ERROR }

enum class StructureStatus { VALID, RECOVERABLE, DAMAGED, UNKNOWN }

enum class FontEmbedding { EMBEDDED_FULL, EMBEDDED_SUBSET, NOT_EMBEDDED, STANDARD_14, UNKNOWN }

enum class ToUnicodeStatus { PRESENT, MISSING, INCOMPLETE, BROKEN, NOT_REQUIRED, UNKNOWN }

enum class FontIssue {
    NOT_EMBEDDED,
    MISSING_TO_UNICODE,
    BROKEN_TO_UNICODE,
    CID_TO_GID_PROBLEM,
    ENCODING_MISMATCH,
    MISSING_GLYPHS,
    SUBSTITUTION_LIKELY,
    DEVANAGARI_SHAPING_DATA_LOST,
    LEGACY_DEVANAGARI_FONT,
    DEVANAGARI_ORDER_SUSPECT,
    PRIVATE_USE_UNICODE,
}

data class FontFinding(
    val pageNumbers: List<Int>,
    val baseFont: String,
    val subtype: String,
    val embedding: FontEmbedding,
    val encoding: String?,
    val toUnicode: ToUnicodeStatus,
    val isCidKeyed: Boolean,
    val missingGlyphCount: Int?,
    val issues: List<FontIssue>,
    val usedCodeCount: Int = 0,
    val unmappedCodeCount: Int = 0,
    val devanagariCharCount: Int = 0,
)

data class ResourceFinding(val pageNumber: Int, val severity: Severity, val description: String)

data class HealthCheckItem(val severity: Severity, val title: String, val detail: String? = null)

/**
 * Repair strategies in strict priority order (lower ordinal = tried first). Replacing a font with a
 * substitute is deliberately LAST: the original font/encoding must be preserved or repaired first.
 */
enum class RepairStrategy {
    PRESERVE_ORIGINAL,
    REBUILD_XREF_AND_STRUCTURE,
    REPAIR_ENCODING_MAP,
    REBUILD_TOUNICODE_FROM_EMBEDDED_FONT,
    RECOVER_ORIGINAL_FONT_DATA,
    REPLACE_WITH_FALLBACK_FONT,
}

data class RepairRecommendation(
    val strategy: RepairStrategy,
    val targetFont: String?,
    val rationale: String,
)

data class HealthReport(
    val structure: StructureStatus,
    val pageCount: Int,
    /** /Count claimed by the page tree root, or null when the tree root is unreadable. */
    val claimedPageCount: Int? = null,
    val unreadablePages: List<Int> = emptyList(),
    val fonts: List<FontFinding>,
    val resources: List<ResourceFinding>,
    val items: List<HealthCheckItem>,
    val recommendations: List<RepairRecommendation>,
)

enum class RepairOutcome { FULL, PARTIAL, NONE }

data class PostRepairValidation(val reopened: Boolean, val pageCountMatches: Boolean, val remainingIssues: List<FontIssue>)

data class DoctorRepairResult(
    val outcome: RepairOutcome,
    val actions: List<String>,
    val validation: PostRepairValidation,
    val userMessage: String,
)

/** Guard that enforces "never replace fonts blindly". */
object RepairStrategyPolicy {
    /**
     * The fallback-font strategy is allowed for a font only after every preserving strategy has
     * been attempted for that same font and none succeeded.
     */
    fun fallbackAllowed(attemptedForFont: Set<RepairStrategy>): Boolean =
        RepairStrategy.entries
            .filter { it != RepairStrategy.REPLACE_WITH_FALLBACK_FONT && it != RepairStrategy.PRESERVE_ORIGINAL }
            .all { it in attemptedForFont }

    fun ordered(recommendations: List<RepairRecommendation>): List<RepairRecommendation> =
        recommendations.sortedBy { it.strategy.ordinal }
}
