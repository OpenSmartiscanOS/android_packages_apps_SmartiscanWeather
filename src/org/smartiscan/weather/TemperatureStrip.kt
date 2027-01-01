package org.smartiscan.weather

import kotlin.math.abs

internal sealed interface TemperatureRow {
    data class Number(val value: Int, val phase: Int) : TemperatureRow
    data class Blur(val digits: Int) : TemperatureRow
}

// The unit switch uses two long blur rows even when the displayed values differ by only two.
// A zero intermediate value has no long blur artwork in A11 and retains an empty row.
internal fun temperatureStrip(first: Int, last: Int, unitChange: Boolean,
                              availableBlur: Set<Int>): List<TemperatureRow> {
    val count = abs(last-first)
    if (count < 2) return emptyList()
    val step = if (first < last) 1 else -1
    fun digits(value: Int) = if (value == 0) 0 else abs(value).toString().length
    val middle = listOf(digits(first+2*step),digits(last-2*step))
    if (unitChange && middle.all { it == 0 || it in availableBlur }) return buildList {
        for (i in 0..2) add(TemperatureRow.Number(first+i*step,i))
        middle.forEach { add(TemperatureRow.Blur(it)) }
        for (i in 2 downTo 0) add(TemperatureRow.Number(last-i*step,i))
    }
    return (0..count).map { i ->
        TemperatureRow.Number(first+i*step,if (unitChange) minOf(i,count-i,2) else 0)
    }
}
