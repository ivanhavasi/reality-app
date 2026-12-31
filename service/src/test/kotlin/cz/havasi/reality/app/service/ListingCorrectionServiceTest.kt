package cz.havasi.reality.app.service

import cz.havasi.reality.app.model.Apartment
import cz.havasi.reality.app.model.BuildingType
import cz.havasi.reality.app.model.Locality
import cz.havasi.reality.app.model.PlaceCategory
import cz.havasi.reality.app.model.TransactionType
import cz.havasi.reality.app.model.command.CorrectListingCommand
import cz.havasi.reality.app.model.type.ProviderType.BEZREALITKY
import cz.havasi.reality.app.model.type.ProviderType.IDNES
import cz.havasi.reality.app.model.type.ProviderType.SREALITY
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.test.assertEquals
import kotlin.test.assertNull

internal class ListingCorrectionServiceTest {
    private val batch = mutableListOf<Apartment>()
    private val fixture = RealEstateServiceFixture(
        listOf(FakeProvider("portal") { page -> if (page == 0) batch.toList() else emptyList() }),
        streets = mapOf("Sokolovská" to listOf(segment(50.0922, 14.4530, "Sokolovská, Karlín, Praha"))),
    )
    private val repository get() = fixture.repository

    init {
        fixture.places.stored[PlaceCategory.METRO] = listOf(point("Křižíkova", PlaceCategory.METRO, 50.0922, 14.4530))
    }

    private suspend fun see(apartment: Apartment, scrapedAs: BuildingType = apartment.mainCategory) {
        batch.clear()
        batch += apartment
        fixture.service.fetchAndSaveRealEstate(scrapedAs, TransactionType.SALE)
        fixture.distances.fillMissing()
    }

    private fun Apartment.at(latitude: Double?, longitude: Double?) =
        copy(locality = locality.copy(latitude = latitude, longitude = longitude))

    private suspend fun correct(id: String, change: CorrectListingCommand.() -> CorrectListingCommand) =
        with(repository.byId(id)!!) {
            CorrectListingCommand(
                name = name,
                description = description,
                price = price,
                duplicatePrices = duplicates.map { it.price },
                sizeInM2 = sizeInM2,
                landSizeInM2 = landSizeInM2,
                mainCategory = mainCategory,
                subCategory = subCategory,
                transactionType = transactionType,
                locality = locality,
            )
        }.let { fixture.corrections.correct(id, it.change()) }

    private fun Locality.moved(street: String) =
        copy(street = street, district = "Karlín", latitude = null, longitude = null)

    @Test
    fun `corrected address moves the listing and recalculates what depends on it`() = runTest {
        see(apartment("s1", SREALITY, 50.0, 8_000_000.0).at(50.0755, 14.4378))

        val corrected = correct("s1") { copy(locality = locality.moved("Sokolovská")) }

        assertEquals(corrected, repository.byId("s1"))
        assertEquals("apartment-Praha-Sokolovská-2+kk-SALE", corrected.fingerprint)
        assertEquals(50.0922 to 14.4530, corrected.locality.latitude to corrected.locality.longitude)
        assertEquals(mapOf("s1" to mapOf(PlaceCategory.METRO to 0)), repository.nearbyDistances.toMap())
        assertEquals(listOf("s1"), fixture.notifiedIds)
    }

    @Test
    fun `pin placed by hand wins over the address`() = runTest {
        see(apartment("s1", SREALITY, 50.0, 8_000_000.0))
        val asked = fixture.geocoder.asked.size

        val corrected = correct("s1") {
            copy(locality = locality.moved("Sokolovská").copy(latitude = 50.1, longitude = 14.5))
        }

        assertEquals(50.1 to 14.5, corrected.locality.latitude to corrected.locality.longitude)
        assertEquals(asked, fixture.geocoder.asked.size)
    }

    @Test
    fun `address that can't be found needs a pin and changes nothing`() = runTest {
        see(apartment("s1", SREALITY, 50.0, 8_000_000.0).at(50.0755, 14.4378))
        val before = repository.byId("s1")

        assertThrows<UnknownAddressException> { correct("s1") { copy(locality = locality.moved("Neznámá")) } }

        assertEquals(before, repository.byId("s1"))
    }

    @Test
    fun `listing nobody could locate can still have its price corrected`() = runTest {
        see(apartment("i1", IDNES, 50.0, 8_000_000.0))

        val corrected = correct("i1") { copy(price = 9_000_000.0) }

        assertNull(corrected.locality.latitude)
        assertEquals(180_000.0, corrected.pricePerM2)
    }

    @Test
    fun `size changes the price per m2 on every portal`() = runTest {
        see(apartment("s1", SREALITY, 50.0, 8_000_000.0))
        see(apartment("b1", BEZREALITKY, 50.0, 7_500_000.0))

        val corrected = correct("s1") { copy(sizeInM2 = 75.0, duplicatePrices = listOf(6_000_000.0)) }

        assertEquals(8_000_000.0 / 75, corrected.pricePerM2)
        assertEquals(80_000.0, corrected.duplicates.single().pricePerM2)
    }

    @Test
    fun `portal repeating the wrong data doesn't bring it back`() = runTest {
        val original = apartment("s1", SREALITY, 50.0, 1_000.0).at(50.0755, 14.4378)
        val copy = apartment("b1", BEZREALITKY, 50.0, 500.0)
        see(original)
        see(copy)
        val corrected = correct("s1") {
            copy(
                price = 8_000_000.0,
                duplicatePrices = listOf(7_900_000.0),
                sizeInM2 = 75.0,
                locality = locality.moved("Sokolovská"),
            )
        }
        val notified = fixture.notifiedIds

        see(original)
        see(copy)

        assertEquals(listOf(corrected), repository.stored)
        assertEquals(notified, fixture.notifiedIds)
    }

    @Test
    fun `corrected type survives the portal listing it under the old one`() = runTest {
        val original = apartment("s1", SREALITY, 50.0, 8_000_000.0)
        see(original)
        val corrected = correct("s1") { copy(mainCategory = BuildingType.HOUSE, subCategory = "VILLA") }

        see(original)

        assertEquals("house-Praha-SALE-50", corrected.fingerprint)
        assertEquals(listOf(corrected), repository.stored)
        assertEquals(listOf("s1"), fixture.notifiedIds)
    }

    @Test
    fun `real price drop after a correction is still kept`() = runTest {
        val original = apartment("s1", SREALITY, 50.0, 7_000_000.0)
        see(original)
        correct("s1") { copy(price = 8_000_000.0) }
        correct("s1") { copy(price = 8_100_000.0) }

        see(original)
        see(original.copy(price = 6_500_000.0))

        assertEquals(listOf(6_500_000.0), repository.byId("s1")!!.duplicates.map { it.price })
    }

    @Test
    fun `unknown listing can't be corrected`() = runTest {
        see(apartment("s1", SREALITY, 50.0, 8_000_000.0))
        assertThrows<NoSuchElementException> {
            fixture.corrections.correct(
                "missing",
                CorrectListingCommand(
                    "n", null, 1.0, emptyList(), 1.0, null, BuildingType.LAND, null, TransactionType.SALE,
                    Locality("Praha", null, null, null, 50.0, 14.0),
                ),
            )
        }
    }
}
