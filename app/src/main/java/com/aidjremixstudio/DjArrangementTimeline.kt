package com.aidjremixstudio

/** Deterministic section map for offline DJ arrangement rendering. */
data class DjArrangementSection(
    val name: String,
    val start: Float,
    val end: Float,
    val beatMultiplier: Float,
    val mixGain: Float,
    val effectMultiplier: Float
)

object DjArrangementTimeline {
    fun forGenre(genre: String): List<DjArrangementSection> {
        val energetic = genre in setOf("Funkot", "Breakbeat", "EDM", "Techno", "Trance", "Dangdut Koplo")
        val slow = genre in setOf("Slow Bass", "Lo-fi")
        val introGain = if (slow) 0.68f else 0.72f
        val dropGain = if (energetic) 1.0f else 0.92f
        val buildBeat = if (energetic) 0.62f else 0.42f
        return listOf(
            DjArrangementSection("INTRO", 0f, 0.12f, 0.18f, introGain, 0.35f),
            DjArrangementSection("BUILD-UP", 0.12f, 0.28f, buildBeat, 0.86f, 0.82f),
            DjArrangementSection("DROP", 0.28f, 0.62f, 1.0f, dropGain, 1.0f),
            DjArrangementSection("BREAKDOWN", 0.62f, 0.78f, 0.12f, 0.76f, 0.55f),
            DjArrangementSection("FINAL DROP / OUTRO", 0.78f, 1f, if (energetic) 0.88f else 0.72f, if (slow) 0.82f else 0.94f, 0.88f)
        )
    }

    fun at(progress: Float, genre: String): DjArrangementSection {
        val p = progress.coerceIn(0f, 1f)
        return forGenre(genre).firstOrNull { p >= it.start && p < it.end }
            ?: forGenre(genre).last()
    }
}
