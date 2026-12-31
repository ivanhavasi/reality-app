package cz.havasi.reality.app.service.util

import cz.havasi.reality.app.model.Coordinates
import org.junit.jupiter.api.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal class NearestPointIndexTest {
    private val random = Random(7)
    private fun somewhere() = Coordinates(random.nextDouble(49.85, 50.25), random.nextDouble(14.10, 14.80))

    @Test
    fun `finds the same nearest point as checking every one`() {
        listOf(1, 5, 60, 3_000).forEach { count ->
            val points = List(count) { somewhere() }
            val index = NearestPointIndex(points)
            repeat(1_000) {
                val center = somewhere()
                val expected = points.minOf { center.distanceInMetersTo(it) }.takeIf { it <= 10_000 }
                assertEquals(expected, index.distanceInMetersToNearest(center, 10_000), "$center among $count points")
            }
        }
    }

    @Test
    fun `nothing in reach, no points and nonsense coordinates`() {
        val prague = Coordinates(50.08, 14.43)
        assertNull(NearestPointIndex(listOf(Coordinates(49.19, 16.60))).distanceInMetersToNearest(prague, 10_000))
        assertNull(NearestPointIndex(emptyList()).distanceInMetersToNearest(prague, 10_000))
        assertNull(NearestPointIndex(listOf(prague)).distanceInMetersToNearest(Coordinates(90.0, 0.0), 10_000))
        assertNull(NearestPointIndex(listOf(prague)).distanceInMetersToNearest(Coordinates(1_000.0, -1_000.0), 10_000))
    }
}
