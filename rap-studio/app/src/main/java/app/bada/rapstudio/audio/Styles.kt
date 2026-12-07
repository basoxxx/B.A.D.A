package app.bada.rapstudio.audio

/** Stili voce pronti: un tocco e la catena è regolata come in un mix vero. */
data class Style(val id: String, val emoji: String, val name: String, val desc: String, val values: Map<Int, Float>) {
    /** Applica lo stile a una copia dei parametri (tonalità, volumi e guadagno mic restano quelli). */
    fun applyTo(params: FloatArray): FloatArray {
        val out = params.copyOf()
        for (id in Param.FX) out[id] = BASE[id] ?: out[id]
        values.forEach { (k, v) -> out[k] = v }
        return out
    }

    companion object {
        // Punto di partenza comune: ogni stile cambia solo ciò che lo caratterizza.
        private val BASE = mapOf(
            Param.AUTOTUNE_ON to 1f, Param.SPEED to 0.8f, Param.AMOUNT to 1f,
            Param.EQ_LOW to 0f, Param.EQ_MID to 2f, Param.EQ_HIGH to 3f, Param.CLEAN to 0.5f,
            Param.GATE to 0.3f, Param.DEESS to 0.45f, Param.COMP to 0.6f, Param.WARMTH to 0.2f,
            Param.DOUBLE to 0f, Param.ECHO to 0f, Param.REVERB to 0.15f, Param.HARMONY to 0f, Param.HARMONY_MIX to 0.5f,
        )

        val ALL = listOf(
            Style("trap", "🤖", "Trap Auto-Tune", "Correzione istantanea, voce robotica e piena",
                mapOf(Param.SPEED to 1f, Param.AMOUNT to 1f, Param.EQ_MID to 2.5f, Param.EQ_HIGH to 4f, Param.CLEAN to 0.6f,
                    Param.COMP to 0.65f, Param.WARMTH to 0.25f, Param.DOUBLE to 0.35f, Param.ECHO to 0.22f, Param.REVERB to 0.25f, Param.GATE to 0.4f)),
            Style("melodic", "🌙", "Trap melodico", "Autotune morbido, tanto spazio, per i ritornelli",
                mapOf(Param.SPEED to 0.65f, Param.AMOUNT to 0.9f, Param.EQ_MID to 1.5f, Param.EQ_HIGH to 3.5f,
                    Param.COMP to 0.55f, Param.DOUBLE to 0.25f, Param.ECHO to 0.3f, Param.REVERB to 0.42f)),
            Style("harmony", "🎶", "Armonie", "Autotune forte e una seconda voce in terza",
                mapOf(Param.SPEED to 0.95f, Param.HARMONY to 1f, Param.HARMONY_MIX to 0.55f, Param.EQ_HIGH to 3.5f,
                    Param.DOUBLE to 0.2f, Param.ECHO to 0.2f, Param.REVERB to 0.35f)),
            Style("drill", "🥶", "Drill", "Scuro e aggressivo, ottava sotto ed eco a tempo",
                mapOf(Param.SPEED to 0.55f, Param.AMOUNT to 0.7f, Param.EQ_LOW to 1.5f, Param.EQ_MID to 3f, Param.EQ_HIGH to 1f,
                    Param.CLEAN to 0.7f, Param.WARMTH to 0.5f, Param.COMP to 0.75f, Param.DOUBLE to 0.15f, Param.ECHO to 0.35f,
                    Param.REVERB to 0.12f, Param.HARMONY to 3f, Param.HARMONY_MIX to 0.3f)),
            Style("rap", "🎤", "Rap pulito", "Niente autotune: voce davanti, chiara e compressa",
                mapOf(Param.AUTOTUNE_ON to 0f, Param.GATE to 0.4f, Param.CLEAN to 0.6f, Param.EQ_MID to 3f, Param.EQ_HIGH to 2.5f,
                    Param.DEESS to 0.5f, Param.COMP to 0.75f, Param.WARMTH to 0.3f, Param.ECHO to 0.1f, Param.REVERB to 0.1f)),
            Style("natural", "🎧", "Voce naturale", "Intonata ma senza che si senta l'autotune",
                mapOf(Param.SPEED to 0.25f, Param.AMOUNT to 0.6f, Param.EQ_MID to 1f, Param.EQ_HIGH to 2f,
                    Param.COMP to 0.45f, Param.WARMTH to 0.1f, Param.REVERB to 0.15f)),
            Style("radio", "📻", "Radio / Lo-fi", "Effetto telefono per intro e ritornelli",
                mapOf(Param.SPEED to 0.8f, Param.AMOUNT to 0.8f, Param.EQ_LOW to -12f, Param.EQ_MID to 9f, Param.EQ_HIGH to -12f,
                    Param.CLEAN to 1f, Param.WARMTH to 0.8f, Param.COMP to 0.8f, Param.ECHO to 0.2f, Param.REVERB to 0.08f)),
        )

        fun byId(id: String?) = ALL.firstOrNull { it.id == id }
    }
}
