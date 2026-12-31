package cz.havasi.reality.app.service

import cz.havasi.reality.app.model.Apartment
import cz.havasi.reality.app.model.BuildingType
import cz.havasi.reality.app.model.PlaceCategory
import cz.havasi.reality.app.model.TransactionType
import cz.havasi.reality.app.model.type.ProviderType.BEZREALITKY
import cz.havasi.reality.app.model.type.ProviderType.SREALITY
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

internal class ListingDistanceServiceTest {
    private val batch = mutableListOf<Apartment>()
    private val fixture = RealEstateServiceFixture(
        listOf(FakeProvider("portal") { page -> if (page == 0) batch.toList() else emptyList() }),
    )
    private val distances get() = fixture.repository.nearbyDistances

    init {
        fixture.places.stored[PlaceCategory.TRAIN] = listOf(point("Station", PlaceCategory.TRAIN, 50.0765, 14.4378))
    }

    private fun Apartment.at(latitude: Double?, longitude: Double?) =
        copy(locality = locality.copy(latitude = latitude, longitude = longitude))

    private suspend fun see(apartment: Apartment) {
        batch.clear()
        batch += apartment
        fixture.service.fetchAndSaveRealEstate(BuildingType.APARTMENT, TransactionType.SALE)
    }

    @Test
    fun `scrape measures new listings and leaves out those without coordinates`() = runTest {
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
}
