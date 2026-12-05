package ch.lkmc.shutterweave.core

/** Reproducible numerical smoke fixture. Real probe replay requires retained pixel samples. */
fun main() {
    val chart = floatArrayOf(.02f,.2f,1f)
    val short = LinearFrame(1, 1, chart.copyOf(), booleanArrayOf(true))
    val long = LinearFrame(1, 1, floatArrayOf(.02f,.2f,1f), booleanArrayOf(true))
    val merged = fuseBrackets(short, listOf(short,long), listOf(floatArrayOf(1f),floatArrayOf(4f)), booleanArrayOf(false))
    check(merged.valid[0] && merged.rgb.indices.all { kotlin.math.abs(merged.rgb[it] - chart[it]) < 1e-6f })
    val weighted = LinearRgbAverage(1,1); weighted.add(short,1.0); weighted.add(long,4.0)
    check(weighted.render().rgb.indices.all { kotlin.math.abs(weighted.render().rgb[it] - chart[it]) < 1e-6f })
    val trails = LightTrailAccumulator(short,.1f); repeat(1000) { trails.add(short) }
    check(trails.render().rgb.contentEquals(chart))
    println("PASS: generated linear chart, exposure-weighted mean, static trail threshold")
}
