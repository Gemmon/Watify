package app.watify.core

/** The time in ms since the epoch; tests move it by hand. */
fun interface Clock {
    fun nowMillis(): Long
}

object SystemClock : Clock {
    override fun nowMillis(): Long = System.currentTimeMillis()
}
