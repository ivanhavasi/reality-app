package cz.havasi.reality.app.service

import cz.havasi.reality.app.model.Apartment
import cz.havasi.reality.app.model.BuildingType
import cz.havasi.reality.app.model.DistancesProgress
import cz.havasi.reality.app.model.PlaceCategory
import cz.havasi.reality.app.model.TransactionType
import cz.havasi.reality.app.model.type.ProviderType.BEZREALITKY
import cz.havasi.reality.app.model.type.ProviderType.SREALITY
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class ListingDistanceServiceTest {
    private val batch = mutableListOf<Apartment>()
    private val fixture = RealEstateServiceFixture(
        listOf(FakeProvider("portal") { page -> if (page == 0) batch.toList() else emptyList() }),
    )
    private val listings get() = fixture.repository
    private val places get() = fixture.places
    private val distances get() = fixture.repository.nearbyDistances

    init {
        places.stored[PlaceCategory.TRAIN] = listOf(point("Station", PlaceCategory.TRAIN, 50.0765, 14.4378))
    }

    private fun Apartment.at(latitude: Double?, longitude: Double?) =
        copy(locality = locality.copy(latitude = latitude, longitude = longitude))

    private suspend fun see(apartment: Apartment) {
        batch.clear()
        batch += apartment
        fixture.service.fetchAndSaveRealEstate(BuildingType.APARTMENT, TransactionType.SALE)
        fixture.distances.fillMissing()
    }

    private fun store(count: Int, random: Random = Random(1)) {
        listings.stored += (1..count).map {
            apartment("l$it", SREALITY, 54.0, 8_000_000.0).at(random.nextDouble(49.95, 50.17), random.nextDouble(14.25, 14.68))
        }
    }

    @Test
    fun `new listings are measured, those without coordinates left out`() = runTest {
        see(apartment("located", SREALITY, 54.0, 8_000_000.0).at(50.0755, 14.4378))
        see(apartment("unlocated", SREALITY, 90.0, 9_000_000.0).at(null, null))

        assertEquals(mapOf("located" to mapOf(PlaceCategory.TRAIN to 111)), distances.toMap())
    }

    @Test
    fun `listing is measured once it gets coordinates from a copy`() = runTest {
        see(apartment("s1", SREALITY, 54.0, 8_000_000.0).at(null, null))
        assertEquals(emptyMap(), distances.toMap())

        see(apartment("b1", BEZREALITKY, 54.0, 8_000_000.0).at(50.0755, 14.4378))

        assertEquals(mapOf("s1" to mapOf(PlaceCategory.TRAIN to 111)), distances.toMap())
    }

    @Test
    fun `many listings are calculated without lookups and get the same distances`() = runTest {
        val random = Random(2)
        PlaceCategory.entries.filter { it != PlaceCategory.CINEMA }.forEach { category ->
            places.stored[category] =
                (1..30).map { point("$category-$it", category, random.nextDouble(49.91, 50.21), random.nextDouble(14.18, 14.75)) }
        }
        store(1_200)

        val reported = mutableListOf<DistancesProgress>()
        fixture.distances.fillMissing { reported += it }

        assertEquals(0, places.lookups)
        assertEquals(listOf(0, 500, 1_000, 1_200), reported.map { it.listingsMeasured })
        assertEquals(setOf(1_200), reported.map { it.listingsToMeasure }.toSet())
        val nearby = NearbyPlacesService(places)
        listings.stored.forEach { listing ->
            val expected = nearby.find(listing).associate { it.category to it.distanceInMeters }
            val actual = distances.getValue(listing.id)
            assertEquals(expected.keys, actual.keys)
            assertTrue(expected.all { (category, meters) -> abs(meters - actual.getValue(category)) <= 1 })
        }
    }

    @Test
    fun `newest listings go first and a batch that can't be saved is left for the next run`() = runTest {
        store(1_200)
        listings.unsavableId = "l1200"

        fixture.distances.fillMissing()

        assertEquals("l700", distances.keys.first())
        assertEquals(700, distances.size)

        listings.unsavableId = null
        fixture.distances.fillMissing()
        assertEquals(1_200, distances.size)
    }

    @Test
    fun `listing whose lookup fails doesn't hold up the others`() = runTest {
        store(3)
        val broken = listings.stored[1].locality.latitude
        places.onLookup = { if (it.latitude == broken) error("bad coordinates") }

        fixture.distances.fillMissing()

        assertEquals(setOf("l1", "l3"), distances.keys)
    }

    @Test
    fun `runs started together measure each listing once`() = runTest {
        store(3)

        repeat(3) { launch { fixture.distances.fillMissing() } }
        testScheduler.advanceUntilIdle()

        assertEquals(3 * PlaceCategory.entries.size, places.lookups)
    }
}
