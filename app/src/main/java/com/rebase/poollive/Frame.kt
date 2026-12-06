package com.rebase.poollive

data class P(val x: Double, val y: Double)
data class Seg(val a: P, val b: P)
data class Hit(val ballId: Int, val cueCenter: P, val objectCenter: P)

/** One decoded game frame. All coordinates are game units. */
data class Frame(
    val seq: Long,
    val cue: P,
    val aim: P,
    val cuePath: List<Seg>,
    val hit: Hit?,
    val objectPath: List<Seg>,
    val cueAfterPath: List<Seg>,
)

object FrameParser {
    /** Parses the lines between "FRAME" and "END". Returns null if anything is malformed. */
    fun parse(lines: List<String>): Frame? {
        return try {
            var seq = 0L
            var cue: P? = null
            var aim: P? = null
            var hit: Hit? = null
            val cuePath = ArrayList<Seg>()
            val objectPath = ArrayList<Seg>()
            val cueAfter = ArrayList<Seg>()
            for (line in lines) {
                val t = line.trim().split(' ')
                when (t[0]) {
                    "FRAME" -> seq = t[1].toLong()
                    "CUE" -> cue = P(t[1].toDouble(), t[2].toDouble())
                    "AIM" -> aim = P(t[1].toDouble(), t[2].toDouble())
                    "SEG" -> cuePath.add(seg(t))
                    "OSEG" -> objectPath.add(seg(t))
                    "CSEG" -> cueAfter.add(seg(t))
                    "HIT" -> hit = Hit(
                        t[1].toInt(),
                        P(t[2].toDouble(), t[3].toDouble()),
                        P(t[4].toDouble(), t[5].toDouble()),
                    )
                }
            }
            if (cue == null || aim == null) null else Frame(seq, cue, aim, cuePath, hit, objectPath, cueAfter)
        } catch (e: Exception) {
            null
        }
    }

    private fun seg(t: List<String>) =
        Seg(P(t[1].toDouble(), t[2].toDouble()), P(t[3].toDouble(), t[4].toDouble()))
}
