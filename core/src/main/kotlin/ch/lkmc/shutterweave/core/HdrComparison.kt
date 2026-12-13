package ch.lkmc.shutterweave.core

/** Reversing alternate rounds balances time and temperature across the three recipes. */
object HdrComparison {
    private val forward = listOf(StackRecipe.SHORT_ONLY, StackRecipe.BRACKETED, StackRecipe.LONG_ONLY)
    private val pair = forward + forward.reversed()
    @JvmField val runs = pair + pair
}
