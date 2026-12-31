package cz.havasi.reality.app.service

import cz.havasi.reality.app.model.Apartment
import cz.havasi.reality.app.model.Coordinates
import cz.havasi.reality.app.model.ListingLocation
import cz.havasi.reality.app.model.Locality
import cz.havasi.reality.app.model.command.CorrectListingCommand
import cz.havasi.reality.app.service.repository.ApartmentRepository
import cz.havasi.reality.app.service.util.constructFingerprint
import jakarta.enterprise.context.ApplicationScoped
import java.time.OffsetDateTime
import java.time.ZoneOffset.UTC

// fixes what a portal or a scraper got wrong and recalculates what is stored with the listing. The price against the
// area, nearby places and market statistics are calculated when read, so they follow. Nobody is notified
@ApplicationScoped
public class ListingCorrectionService(
    private val apartmentRepository: ApartmentRepository,
    private val realEstateService: RealEstateService,
    private val addressLocator: AddressLocator,
    private val listingDistanceService: ListingDistanceService,
) {
    // throws NoSuchElementException for an unknown listing and UnknownAddressException when it can't be located
    public suspend fun correct(id: String, command: CorrectListingCommand): Apartment {
        val stored = realEstateService.getById(id)
        val locality = command.locality.located(stored.locality)
        val corrected = stored.copy(
            fingerprint = constructFingerprint(
                command.mainCategory,
                locality,
                command.subCategory ?: "",
                command.transactionType,
                command.sizeInM2,
            ),
            name = command.name,
            description = command.description,
            price = command.price,
            pricePerM2 = command.price / command.sizeInM2,
            portalPrice = portalPrice(stored.price, stored.portalPrice, command.price),
            sizeInM2 = command.sizeInM2,
            landSizeInM2 = command.landSizeInM2,
            mainCategory = command.mainCategory,
            subCategory = command.subCategory,
            transactionType = command.transactionType,
            locality = locality,
            duplicates = stored.duplicates.mapIndexed { index, duplicate ->
                val price = command.duplicatePrices.getOrElse(index) { duplicate.price }
                duplicate.copy(
                    price = price,
                    pricePerM2 = price / command.sizeInM2,
                    portalPrice = portalPrice(duplicate.price, duplicate.portalPrice, price),
                )
            },
            correctedAt = OffsetDateTime.now(UTC),
        )
        if (!apartmentRepository.correct(corrected)) {
            throw NoSuchElementException("Apartment with id $id not found")
        }
        locality.coordinates()?.let { listingDistanceService.measure(ListingLocation(corrected.id, it)) }
        return corrected
    }

    private suspend fun Locality.located(stored: Locality): Locality {
        if (coordinates() != null) return this
        val located = addressLocator.locate(this)
        return when {
            located != null -> copy(latitude = located.latitude, longitude = located.longitude)
            // the listing had no position before either, and its address isn't what is being corrected
            stored.coordinates() == null && hasSameAddressAs(stored) -> this
            else -> throw UnknownAddressException("The address wasn't found on the map, place the pin by hand")
        }
    }

    private fun Locality.hasSameAddressAs(other: Locality) =
        city == other.city && district == other.district && street == other.street

    private fun Locality.coordinates(): Coordinates? =
        latitude?.let { latitude -> longitude?.let { longitude -> Coordinates(latitude, longitude) } }

    private fun portalPrice(storedPrice: Double, storedPortalPrice: Double?, correctedPrice: Double): Double? =
        storedPortalPrice ?: storedPrice.takeIf { it != correctedPrice }
}

public class UnknownAddressException(message: String) : RuntimeException(message)
