package com.winlator.star.sd888

/**
 * Core turns: from [Sd888Settings.turnsAt] one fast core rests while the others work, and they take turns; from
 * [Sd888Settings.primeOutAt] the fastest (and hottest) core stays out. The small cores always stay available.
 *
 * Pure logic, no device access: [Sd888Session] reads the sensors and moves the threads.
 */
object CoreTurns {
    enum class Phase(val label: String) { ALL("all cores"), TURNS("taking turns"), PRIME_OUT("fastest core out") }

    /** Going back up needs the board this far below the step, and [UP_HOLD_S] seconds since the last change. */
    const val BACK_C = 1.0
    const val UP_HOLD_S = 20.0

    /** The phone's cores: every number, the fast ones in the order they rest (fastest first), and the fastest. */
    data class Cores(val count: Int, val fast: List<Int>) {
        val prime: Int get() = fast.first()
        val small: List<Int> get() = (0 until count).filter { it !in fast }
        /** Turns need three fast cores left to work. */
        val canTurn: Boolean get() = fast.size >= 4 && small.isNotEmpty()
    }

    /** [ratings]: each core's top speed (only relative size matters, 0 = unknown), as CpuTopology reads them. */
    fun cores(ratings: IntArray, isFast: (Int) -> Boolean): Cores =
        Cores(ratings.size, ratings.indices.filter(isFast)
            .sortedWith(compareByDescending<Int> { ratings[it] }.thenByDescending { it }))

    class Governor {
        var phase = Phase.ALL
            private set
        private var since = Double.NEGATIVE_INFINITY

        fun update(t: Double, boardC: Double?, turnsAt: Double, primeOutAt: Double): Phase {
            if (boardC == null) return phase
            val held = t - since >= UP_HOLD_S
            val up = when {
                boardC >= primeOutAt -> Phase.PRIME_OUT
                boardC >= turnsAt -> Phase.TURNS
                else -> Phase.ALL
            }
            val next = when {
                up > phase -> up
                phase == Phase.PRIME_OUT && boardC <= primeOutAt - BACK_C && held ->
                    if (boardC > turnsAt - BACK_C) Phase.TURNS else Phase.ALL
                phase == Phase.TURNS && boardC <= turnsAt - BACK_C && held -> Phase.ALL
                else -> phase
            }
            if (next != phase) {
                phase = next
                since = t
            }
            return phase
        }

        fun reset() {
            phase = Phase.ALL
            since = Double.NEGATIVE_INFINITY
        }
    }

    class Rotation {
        private var index = 0
        private var turnStart = Double.NaN

        /**
         * The fast core that rests now, or null. [off] = cores the phone itself has switched off: then nobody else
         * rests, because the game needs every fast core that is left. The fastest one stays out while it is the one
         * that is off, so the game does not jump back on it for the seconds between its return and the next look.
         */
        fun resting(t: Double, phase: Phase, cores: Cores, off: Set<Int>, turnSeconds: Int): Int? {
            if (phase != Phase.TURNS) turnStart = Double.NaN
            if (!cores.canTurn) return null
            if (phase == Phase.PRIME_OUT && cores.prime in off) return cores.prime
            if (cores.fast.any { it in off }) return null
            return when (phase) {
                Phase.ALL -> null
                Phase.PRIME_OUT -> cores.prime
                Phase.TURNS -> {
                    if (turnStart.isNaN()) {
                        index = 0
                        turnStart = t
                    } else if (t - turnStart >= turnSeconds) {
                        index = (index + 1) % cores.fast.size
                        turnStart = t
                    }
                    cores.fast[index]
                }
            }
        }
    }

    /**
     * Affinity mask for the game: every core but [resting], within [allowed] (the user's own core choice, 0 = all).
     * Never empty: a choice that leaves nothing is kept as it was.
     */
    fun gameMask(cores: Cores, resting: Int?, allowed: Int): Int {
        val all = (1 shl cores.count) - 1
        val base = if (allowed and all != 0) allowed and all else all
        val mask = if (resting == null) base else base and (1 shl resting).inv()
        return if (mask != 0) mask else base
    }

    fun mask(list: List<Int>): Int = list.fold(0) { m, c -> m or (1 shl c) }
}
