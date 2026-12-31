package cz.havasi.reality.app.model.command

import cz.havasi.reality.app.model.BuildingType
import cz.havasi.reality.app.model.PlaceCategory
import cz.havasi.reality.app.model.TransactionType
import cz.havasi.reality.app.model.util.Paging
import java.time.OffsetDateTime

public data class FindRealEstatesCommand(
    val searchString: String?,
    val transactionType: TransactionType,
    val buildingType: BuildingType,
    val sizeMin: Int,
    val sizeMax: Int,
    val priceMin: Int,
    val priceMax: Int,
    val paging: Paging,
    val subCategories: List<String> = emptyList(),
    val withCoordinates: Boolean = false,
    // created or last updated (a duplicate from a new portal or a lower price) at or after this time
    val updatedAfter: OffsetDateTime? = null,
    // meters to the nearest place; a listing has to be within all of them, one without coordinates never is
    val maxDistances: Map<PlaceCategory, Int> = emptyMap(),
)
