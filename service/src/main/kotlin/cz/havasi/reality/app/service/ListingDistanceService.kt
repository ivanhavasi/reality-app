package cz.havasi.reality.app.service

import cz.havasi.reality.app.model.DistancesProgress
import cz.havasi.reality.app.model.ListingLocation
import cz.havasi.reality.app.model.PlaceCategory
import cz.havasi.reality.app.service.repository.ApartmentRepository
import cz.havasi.reality.app.service.repository.PlaceRepository
import cz.havasi.reality.app.service.util.NearestPointIndex
import io.quarkus.logging.Log
import jakarta.enterprise.context.ApplicationScoped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// stores how far each listing is from the nearest place of every category, so listings can be filtered by it.
// Runs outside the portal lock: scraping never waits for it
@ApplicationScoped
public class ListingDistanceService(
    private val apartmentRepository: ApartmentRepository,
    private val placeRepository: PlaceRepository,
    private val nearbyPlacesService: NearbyPlacesService,
) {
    // a run that waited reads what is left to measure only after the previous one finished
    private val oneAtATime = Mutex()

    // new listings and those that got coordinates since the last run; whatever fails here is picked up next time
    public suspend fun fillMissing(onProgress: (DistancesProgress) -> Unit = {}) {
        try {
            measure(withoutDistancesOnly = true, onProgress)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error("Measuring distances to nearby places failed", e)
        }
    }

    // after the places themselves changed
    public suspend fun refreshAll(onProgress: (DistancesProgress) -> Unit = {}) {
        measure(withoutDistancesOnly = false, onProgress)
    }

    // doesn't wait for a running bulk measurement: somebody is waiting for this one. If it fails, the next run picks it up
    public suspend fun measure(listing: ListingLocation) {
        lookUp(listOf(listing)).takeIf { it.isNotEmpty() }?.let { save(it) }
    }

    private suspend fun measure(withoutDistancesOnly: Boolean, onProgress: (DistancesProgress) -> Unit) = oneAtATime.withLock {
        val listings = apartmentRepository.findLocations(withoutDistancesOnly)
        if (listings.isEmpty()) return@withLock

        Log.info("Measuring distances to nearby places for ${listings.size} listings")
        var progress = DistancesProgress(listingsToMeasure = listings.size)
        onProgress(progress)
        val distancesOf: suspend (List<ListingLocation>) -> Map<String, Map<PlaceCategory, Int>> =
            if (listings.size <= MAX_LOOKUPS) ::lookUp else calculator()
        listings.chunked(BATCH_SIZE).forEach { batch ->
            progress = progress.copy(listingsMeasured = progress.listingsMeasured + save(distancesOf(batch)))
            onProgress(progress)
        }
        Log.info("Measured distances to nearby places for ${progress.listingsMeasured} of ${listings.size} listings")
    }

    // a scrape brings a handful of listings: asking the database is cheaper than loading every place
    private suspend fun lookUp(listings: List<ListingLocation>): Map<String, Map<PlaceCategory, Int>> =
        listings.mapNotNull { listing ->
            try {
                listing.id to nearbyPlacesService.find(listing.coordinates).associate { it.category to it.distanceInMeters }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.error("Looking up places near listing ${listing.id} failed", e)
                null
            }
        }.toMap()

    // the whole catalogue would take hundreds of thousands of lookups, so it is calculated from places kept in memory
    private suspend fun calculator(): suspend (List<ListingLocation>) -> Map<String, Map<PlaceCategory, Int>> {
        val indexes = PlaceCategory.entries.associateWith { category ->
            val points = placeRepository.findPoints(category)
            withContext(Dispatchers.Default) { NearestPointIndex(points) }
        }
        return { listings ->
            // off the caller's thread: scheduled jobs run on the event loop, which must not be blocked
            withContext(Dispatchers.Default) {
                listings.associate { listing ->
                    listing.id to indexes
                        .mapValues { (_, index) ->
                            index.distanceInMetersToNearest(listing.coordinates, MAX_NEARBY_DISTANCE_IN_METERS)?.roundToInt()
                        }
                        .filterNotNullValues()
                }
            }
        }
    }

    // returns how many were saved; a failed batch doesn't stop the rest
    private suspend fun save(distances: Map<String, Map<PlaceCategory, Int>>): Int =
        try {
            apartmentRepository.bulkUpdateNearbyDistances(distances)
            distances.size
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.error("Saving distances of ${distances.size} listings failed", e)
            0
        }

    private fun <K, V : Any> Map<K, V?>.filterNotNullValues(): Map<K, V> =
        entries.mapNotNull { (key, value) -> value?.let { key to it } }.toMap()
}

private const val MAX_LOOKUPS = 100
private const val BATCH_SIZE = 500
