package app.watify.core

/** Źródło czasu (ms od epoki). W testach sterowany ręcznie. */
fun interface Clock {
    fun nowMillis(): Long
}

object SystemClock : Clock {
    override fun nowMillis(): Long = System.currentTimeMillis()
}
