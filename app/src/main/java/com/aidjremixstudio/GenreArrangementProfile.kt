package com.aidjremixstudio

/** Coordinated offline starter presets for the existing four-stem DJ mixer. */
data class GenreArrangementProfile(
    val name: String,
    val targetBpm: Float,
    val beatEnabled: Boolean,
    val beatStyle: String,
    val beatLevel: Float,
    val stemGains: List<Float>,
    val eqLowDb: Float,
    val eqMidDb: Float,
    val eqHighDb: Float,
    val filterMode: String,
    val filterDepth: Float,
    val echoMode: String,
    val echoDepth: Float,
    val performanceMode: String,
    val performanceAmount: Float,
    val compressorAmount: Float,
    val limiterCeilingDb: Float,
    val outputGainDb: Float
) {
    companion object {
        fun forGenre(genre: String): GenreArrangementProfile {
            val p = when (genre) {
                "Funkot" -> GenreArrangementProfile("Funkot", 150f, true, "Funkot", .72f, listOf(.95f, .92f, .78f, .88f), 4f, 0f, 2f, "High-pass", .18f, "Echo 1/4", .22f, "Beat Roll", .22f, 48f, -1.5f, 0f)
                "Breakbeat" -> GenreArrangementProfile("Breakbeat", 132f, true, "Breakbeat", .68f, listOf(.92f, .88f, .82f, .90f), 3f, 1f, 2f, "Filter Sweep", .24f, "Echo 1/4", .18f, "Off", 0f, 42f, -1.5f, 0f)
                "Slow Bass" -> GenreArrangementProfile("Slow Bass", 92f, true, "Basic", .82f, listOf(.78f, 1f, .82f, .92f), 5f, 0f, 1f, "Off", .2f, "Echo 1/2", .28f, "Off", 0f, 55f, -1.2f, 0f)
                "House" -> GenreArrangementProfile("House", 124f, true, "House", .62f, listOf(.92f, .92f, .86f, .90f), 3f, 1f, 2f, "Low-pass", .16f, "Echo 1/4", .20f, "Off", 0f, 40f, -1.5f, 0f)
                "EDM" -> GenreArrangementProfile("EDM", 128f, true, "Basic", .78f, listOf(.96f, .96f, .88f, .92f), 4f, 1f, 3f, "Filter Sweep", .32f, "Echo 1/4", .24f, "Beat Repeat", .18f, 58f, -1.2f, .5f)
                "Techno" -> GenreArrangementProfile("Techno", 132f, true, "House", .72f, listOf(.96f, .94f, .78f, .88f), 4f, -1f, 1f, "Low-pass", .22f, "Echo 1/2", .24f, "Off", 0f, 52f, -1.5f, 0f)
                "Trance" -> GenreArrangementProfile("Trance", 138f, true, "Basic", .62f, listOf(.88f, .90f, .96f, .94f), 2f, 2f, 3f, "Filter Sweep", .42f, "Reverb Hall", .34f, "Off", 0f, 46f, -1.5f, 0f)
                "Dangdut Koplo" -> GenreArrangementProfile("Dangdut Koplo", 108f, true, "Basic", .76f, listOf(.94f, .90f, .90f, .96f), 3f, 2f, 1f, "Off", .2f, "Echo 1/4", .18f, "Stutter", .12f, 50f, -1.5f, 0f)
                "Lo-fi" -> GenreArrangementProfile("Lo-fi", 82f, true, "Basic", .32f, listOf(.58f, .72f, .76f, .90f), 1f, -2f, -3f, "Low-pass", .38f, "Reverb Room", .24f, "Off", 0f, 28f, -2f, -1f)
                else -> GenreArrangementProfile("DJ Remix", 128f, true, "Basic", .65f, listOf(.92f, .92f, .86f, .92f), 3f, 0f, 2f, "Off", .2f, "Echo 1/4", .18f, "Off", 0f, 45f, -1.5f, 0f)
            }
            return p
        }
    }
}
