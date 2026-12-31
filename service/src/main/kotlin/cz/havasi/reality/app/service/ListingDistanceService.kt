package cz.havasi.reality.app.service

import cz.havasi.reality.app.model.ListingLocation
import cz.havasi.reality.app.service.repository.ApartmentRepository
import io.quarkus.logging.Log
import jakarta.enterprise.context.ApplicationScoped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

// stores how far each listing is from the nearest place of every category, so listings can be filtered by it
@ApplicationScoped
public class ListingDistanceService(
    private val apartmentRepository: ApartmentRepository,
    private val nearbyPlacesService: NearbyPlacesService,
) {
    // new listings and those that got coordinates since the last run; whatever fails here is picked up next time
    public suspend fun fillMissing() {
        try {
            val measured = measure(apartmentRepository.findLocations(withoutDistancesOnly = true))
            if (measured > 0) Log.info("Measured distances to nearby places for $measured listings")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error("Measuring distances to nearby places failed", e)
        }
    }

    // after the places themselves changed
    public suspend fun refreshAll(): Int = measure(apartmentRepository.findLocations(withoutDistancesOnly = false))

    private suspend fun measure(listings: List<ListingLocation>): Int {
        listings.chunked(BATCH_SIZE).forEach { batch ->
            val distances = coroutineScope {
                batch
                    .map { listing ->
                        async {
                            listing.id to nearbyPlacesService.find(listing.coordinates).associate { it.category to it.distanceInMeters }
                        }
                    }
                    .awaitAll()
                    .toMap()
            }
            apartmentRepository.bulkUpdateNearbyDistances(distances)
        }
        return listings.size
    }
}

// each listing takes one query per category, all of a batch at once
private const val BATCH_SIZE = 5
