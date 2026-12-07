package com.sahiljadhav.pdfstudio.engine.core

sealed interface SplitSpec {
    data class Ranges(val ranges: List<PageRange>) : SplitSpec
    data object EveryPage : SplitSpec
    data class EveryN(val n: Int) : SplitSpec
}

object SplitPlanner {
    fun plan(spec: SplitSpec, pageCount: Int): List<PageRange> {
        require(pageCount >= 1) { "Document has no pages" }
        return when (spec) {
            is SplitSpec.Ranges -> spec.ranges
            SplitSpec.EveryPage -> (1..pageCount).map { PageRange(it, it) }
            is SplitSpec.EveryN -> {
                require(spec.n >= 1) { "N must be at least 1" }
                (1..pageCount step spec.n).map { PageRange(it, minOf(it + spec.n - 1, pageCount)) }
            }
        }
    }

    /** 0-based indices of pages NOT in [removed]. */
    fun remaining(pageCount: Int, removed: Set<Int>): List<Int> = (0 until pageCount).filter { it !in removed }
}
