package cz.havasi.reality.app.service.util

import cz.havasi.reality.app.model.Coordinates
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor

// a grid of roughly 500 m cells: the nearest point is searched for ring by ring around the center's own cell
internal class NearestPointIndex(points: List<Coordinates>) {
    private val cells: Map<Pair<Int, Int>, List<Coordinates>> = points.groupBy { it.row() to it.column() }

    fun distanceInMetersToNearest(center: Coordinates, maxDistanceInMeters: Int): Double? {
        val row = center.row()
        val column = center.column()
        // a cell's width at this latitude, a little less to allow for its change across the search area
        val cellWidth = 0.99 * METERS_PER_DEGREE *
            minOf(CELL_LATITUDE, CELL_LONGITUDE * cos(Math.toRadians(center.latitude)))
        val lastRing = ceil(maxDistanceInMeters / cellWidth).toInt().coerceIn(0, MAX_RINGS)

        var nearest = Double.MAX_VALUE
        for (ring in 0..lastRing) {
            forEachCellOfRing(row, column, ring) { cell ->
                cells[cell]?.forEach { nearest = minOf(nearest, center.distanceInMetersTo(it)) }
            }
            // whatever lies in the next ring is at least this far
            if (nearest <= ring * cellWidth) break
        }
        return nearest.takeIf { it <= maxDistanceInMeters }
    }

    private inline fun forEachCellOfRing(row: Int, column: Int, ring: Int, action: (Pair<Int, Int>) -> Unit) {
        for (rowOffset in -ring..ring) {
            val step = if (abs(rowOffset) == ring || ring == 0) 1 else 2 * ring
            for (columnOffset in -ring..ring step step) {
                action(row + rowOffset to column + columnOffset)
            }
        }
    }

    private fun Coordinates.row() = floor(latitude / CELL_LATITUDE).toInt()
    private fun Coordinates.column() = floor(longitude / CELL_LONGITUDE).toInt()

    private companion object {
        const val METERS_PER_DEGREE = 111_195.0
        const val CELL_LATITUDE = 0.005
        const val CELL_LONGITUDE = 0.0075
        // only matters for nonsense coordinates near the poles, where cells get infinitely narrow
        const val MAX_RINGS = 50
    }
}
