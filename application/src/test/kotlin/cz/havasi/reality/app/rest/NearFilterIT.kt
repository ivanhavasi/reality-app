package cz.havasi.reality.app.rest

import cz.havasi.reality.app.AbstractIT
import cz.havasi.reality.app.helper.ApartmentHelper.APARTMENT
import cz.havasi.reality.app.model.Coordinates
import cz.havasi.reality.app.model.ListingLocation
import cz.havasi.reality.app.model.PlaceCategory.METRO
import cz.havasi.reality.app.model.PlaceCategory.TRAIN
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import kotlinx.coroutines.test.runTest
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.containsInAnyOrder
import org.hamcrest.Matchers.greaterThanOrEqualTo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@QuarkusTest
internal class NearFilterIT : AbstractIT() {
    private suspend fun saveListings() {
        listOf("near-both", "near-train", "unmeasured").forEach { id ->
            apartmentRepository.save(
                APARTMENT.copy(id = id, fingerprint = id, locality = APARTMENT.locality.copy(latitude = 50.0755, longitude = 14.4378)),
            )
        }
        apartmentRepository.save(
            APARTMENT.copy(id = "nowhere", fingerprint = "nowhere", locality = APARTMENT.locality.copy(latitude = null, longitude = null)),
        )
        apartmentRepository.bulkUpdateNearbyDistances(
            mapOf("near-both" to mapOf(TRAIN to 500, METRO to 900), "near-train" to mapOf(TRAIN to 300, METRO to 1_001)),
        )
    }

    @Test
    @TestSecurity(user = "tester", roles = ["USER"])
    fun `list and map keep listings within every given distance`() = runTest {
        saveListings()

        listOf("/api/real-estates", "/api/real-estates/map").forEach { path ->
            given().get(path).then().statusCode(200).body("size()", greaterThanOrEqualTo(3))
            given().get("$path?near=TRAIN:500").then().statusCode(200).body("id", containsInAnyOrder("near-both", "near-train"))
            given().get("$path?near=TRAIN:499").then().statusCode(200).body("id", contains("near-train"))
            given().get("$path?near=TRAIN:500&near=METRO:1000").then().statusCode(200).body("id", contains("near-both"))
        }
    }

    @Test
    @TestSecurity(user = "tester", roles = ["USER"])
    fun `malformed near is rejected`() {
        listOf("AIRPORT:500", "TRAIN", "TRAIN:", "TRAIN:0", "TRAIN:near").forEach {
            given().queryParam("near", it).get("/api/real-estates").then().statusCode(400)
        }
    }

    @Test
    fun `only located listings without distances are left to measure`() = runTest {
        saveListings()

        assertEquals(
            listOf(ListingLocation("unmeasured", Coordinates(50.0755, 14.4378))),
            apartmentRepository.findLocations(withoutDistancesOnly = true),
        )
        assertEquals(
            listOf("unmeasured", "near-train", "near-both"),
            apartmentRepository.findLocations(withoutDistancesOnly = false).map { it.id },
        )
        // stored outside the entity: it must still decode
        assertEquals("near-both", apartmentRepository.findByIdOrFingerprint("near-both", "").single().id)
    }
}
