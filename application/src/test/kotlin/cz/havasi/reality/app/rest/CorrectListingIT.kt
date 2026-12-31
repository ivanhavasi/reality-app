package cz.havasi.reality.app.rest

import com.mongodb.client.model.Filters
import cz.havasi.reality.app.AbstractIT
import cz.havasi.reality.app.helper.ApartmentHelper.APARTMENT
import cz.havasi.reality.app.model.ApartmentDuplicate
import cz.havasi.reality.app.model.PlaceCategory.TRAIN
import cz.havasi.reality.app.model.type.ProviderType.BEZREALITKY
import io.quarkus.test.junit.QuarkusTest
import io.quarkus.test.security.TestSecurity
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import io.smallrye.mutiny.coroutines.awaitSuspending
import kotlinx.coroutines.test.runTest
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.empty
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.notNullValue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@QuarkusTest
internal class CorrectListingIT : AbstractIT() {
    private val locality = mapOf(
        "city" to "Praha",
        "district" to "Karlín",
        "street" to "Sokolovská",
        "streetNumber" to "",
        "latitude" to 50.0922,
        "longitude" to 14.453,
    )
    private val command = mapOf(
        "name" to "Byt 2+kk Karlín",
        "description" to null,
        "price" to 9_000_000,
        "duplicatePrices" to listOf(8_000_000),
        "sizeInM2" to 50,
        "landSizeInM2" to null,
        "mainCategory" to "APARTMENT",
        "subCategory" to "2+kk",
        "transactionType" to "SALE",
        "locality" to locality,
    )

    private fun put(id: String, body: Map<String, Any?>) =
        given().contentType(ContentType.JSON).body(body).put("/api/real-estates/$id").then()

    @Test
    fun `correcting a listing needs a signed-in admin`() {
        put(APARTMENT.id, command).statusCode(401)
    }

    @Test
    @TestSecurity(user = "tester", roles = ["USER"])
    fun `ordinary user can't correct a listing`() {
        put(APARTMENT.id, command).statusCode(403)
    }

    @Test
    @TestSecurity(user = "admin", roles = ["USER", "ADMIN"])
    fun `admin corrects a listing and it is stored recalculated`() = runTest {
        apartmentRepository.save(
            APARTMENT.copy(duplicates = listOf(ApartmentDuplicate("https://example.com/b1", 1.0, 1.0, provider = BEZREALITKY, id = "b1"))),
        )
        apartmentRepository.bulkUpdateNearbyDistances(mapOf(APARTMENT.id to mapOf(TRAIN to 100)))
        val updatedAt = storedEntity().updatedAt

        put(APARTMENT.id, command).statusCode(200)

        given().get("/api/real-estates/${APARTMENT.id}").then()
            .statusCode(200)
            .body("name", equalTo("Byt 2+kk Karlín"))
            .body("pricePerM2", equalTo(180_000.0f))
            .body("portalPrice", equalTo(10_000_000.0f))
            .body("fingerprint", equalTo("apartment-Praha-Sokolovská-2+kk-SALE"))
            .body("locality.district", equalTo("Karlín"))
            .body("locality.streetNumber", equalTo(null))
            .body("duplicates[0].id", equalTo("b1"))
            .body("duplicates[0].pricePerM2", equalTo(160_000.0f))
            .body("duplicates[0].portalPrice", equalTo(1.0f))
            .body("correctedAt", notNullValue())
        assertEquals(updatedAt, storedEntity().updatedAt)
        // the old distance is gone: no places are stored here to measure a new one
        given().get("/api/real-estates?near=TRAIN:500").then().statusCode(200).body("$", empty<Any>())
    }

    @Test
    @TestSecurity(user = "admin", roles = ["USER", "ADMIN"])
    fun `address nobody can locate is refused with a reason`() = runTest {
        apartmentRepository.save(APARTMENT)

        put(APARTMENT.id, command + ("locality" to locality + mapOf("latitude" to null, "longitude" to null)))
            .statusCode(400)
            .body("message", containsString("place the pin"))
    }

    @Test
    @TestSecurity(user = "admin", roles = ["USER", "ADMIN"])
    fun `invalid values and unknown listings are refused`() = runTest {
        listOf(
            "name" to " ",
            "price" to -1,
            "sizeInM2" to 0,
            "mainCategory" to "CASTLE",
            "locality" to locality + ("latitude" to 95.0),
            "locality" to locality + ("longitude" to null),
        ).forEach { put(APARTMENT.id, command + it).statusCode(400) }
        put(APARTMENT.id, command + mapOf("mainCategory" to "HOUSE", "subCategory" to "2+kk")).statusCode(400)
        put("missing", command).statusCode(404)
    }

    private suspend fun storedEntity() =
        apartmentCollection.find(Filters.eq("externalId", APARTMENT.id)).collect().first().awaitSuspending()
}
