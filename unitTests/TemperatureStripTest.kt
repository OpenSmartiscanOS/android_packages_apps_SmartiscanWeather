package org.smartiscan.weather

import org.junit.Assert.*
import org.junit.Test

class TemperatureStripTest {
    private val artwork = setOf(1,2,3)

    @Test fun twoDegreeUnitChangeUsesBothLongBlurRows() {
        val rows = temperatureStrip(-38,-36,true,artwork)
        assertEquals(8,rows.size)
        assertEquals(listOf(TemperatureRow.Blur(2),TemperatureRow.Blur(2)),rows.subList(3,5))
        assertEquals(TemperatureRow.Number(-38,0),rows.first())
        assertEquals(TemperatureRow.Number(-36,0),rows.last())
    }

    @Test fun fiveAndSixDegreeChangesUseTheSameStructure() {
        for (difference in listOf(2,5,6,36)) {
            val rows = temperatureStrip(5,5+difference,true,artwork)
            assertEquals(8,rows.size)
            assertEquals(listOf(0,1,2,2,1,0),rows.filterIsInstance<TemperatureRow.Number>().map { it.phase })
        }
    }

    @Test fun decreasingValuesPreserveEndpointsAndPhases() {
        val rows = temperatureStrip(28,-2,true,artwork)
        assertEquals(TemperatureRow.Number(28,0),rows.first())
        assertEquals(TemperatureRow.Number(-2,0),rows.last())
        assertEquals(listOf(28,27,26,0,-1,-2),rows.filterIsInstance<TemperatureRow.Number>().map { it.value })
    }

    @Test fun negativeUnitChangeAndZeroIntermediateAreDistinct() {
        val negative = temperatureStrip(-55,-67,true,artwork)
        assertEquals(TemperatureRow.Number(-55,0),negative.first())
        assertEquals(TemperatureRow.Number(-67,0),negative.last())
        val crossing = temperatureStrip(-2,28,true,artwork)
        assertEquals(TemperatureRow.Blur(0),crossing[3])
        assertEquals(TemperatureRow.Blur(2),crossing[4])
    }

    @Test fun sameUnitUpdateKeepsUnblurredIntermediateValues() {
        assertEquals(listOf(TemperatureRow.Number(4,0),TemperatureRow.Number(3,0),
            TemperatureRow.Number(2,0)),temperatureStrip(4,2,false,artwork))
    }

    @Test fun missingArtworkFallsBackToNumericRows() {
        val rows = temperatureStrip(-38,-36,true,setOf(1))
        assertEquals(listOf(TemperatureRow.Number(-38,0),TemperatureRow.Number(-37,1),
            TemperatureRow.Number(-36,0)),rows)
        assertTrue(temperatureStrip(-2,28,true,emptySet()).all { it is TemperatureRow.Number })
    }

    @Test fun lessThanTwoDegreesHasNoStrip() {
        assertTrue(temperatureStrip(-40,-40,true,artwork).isEmpty())
        assertTrue(temperatureStrip(-39,-38,true,artwork).isEmpty())
        assertTrue(temperatureStrip(0,1,false,artwork).isEmpty())
    }
}
