package cz.havasi.reality.app.model

import cz.havasi.reality.app.model.type.ProviderType
import io.quarkus.runtime.annotations.RegisterForReflection
import java.time.OffsetDateTime

@RegisterForReflection(registerFullHierarchy = true)
public data class Apartment(
    val id: String,
    val fingerprint: String,
    val name: String,
    val url: String,
    val price: Double,
    val pricePerM2: Double?,
    val sizeInM2: Double,
    val landSizeInM2: Double? = null, // HOUSE only: plot area; sizeInM2 is the usable area
    val currency: CurrencyType,
    val locality: Locality,
    val mainCategory: BuildingType,
    val subCategory: String?,
    val transactionType: TransactionType,
    val images: List<String> = emptyList(),
    val description: String? = null,
    val provider: ProviderType = ProviderType.UNKNOWN,
    val duplicates: List<ApartmentDuplicate> = listOf(),
    val createdAt: OffsetDateTime? = null, // null until stored
    val portalPrice: Double? = null, // what the portal says, when an admin corrected the price
    val correctedAt: OffsetDateTime? = null, // last edited by an admin
)

@RegisterForReflection
public data class ApartmentDuplicate(
    val url: String,
    val price: Double,
    val pricePerM2: Double?,
    val images: List<String> = emptyList(),
    val provider: ProviderType = ProviderType.UNKNOWN,
    val id: String? = null,
    val foundAt: OffsetDateTime? = null, // null until stored, and for some older ones
    val portalPrice: Double? = null, // as in Apartment
)

@RegisterForReflection
public data class Locality(
    val city: String,
    val district: String?,
    val street: String?,
    val streetNumber: String?,
    val latitude: Double?,
    val longitude: Double?,
)

@RegisterForReflection
public enum class CurrencyType {
    CZK,
    EUR,
    USD,
}

@RegisterForReflection
public enum class BuildingType {
    APARTMENT,
    HOUSE,
    LAND,
}

@RegisterForReflection
public enum class TransactionType {
    SALE,
    RENT,
}
