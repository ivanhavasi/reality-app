package cz.havasi.reality.app.model.command

import cz.havasi.reality.app.model.BuildingType
import cz.havasi.reality.app.model.Locality
import cz.havasi.reality.app.model.TransactionType
import io.quarkus.runtime.annotations.RegisterForReflection

// replaces every editable field of a stored listing
@RegisterForReflection
public data class CorrectListingCommand(
    val name: String,
    val description: String?,
    val price: Double,
    val duplicatePrices: List<Double>, // in stored order; copies found since the form was opened are left as they are
    val sizeInM2: Double,
    val landSizeInM2: Double?,
    val mainCategory: BuildingType,
    val subCategory: String?,
    val transactionType: TransactionType,
    val locality: Locality, // without coordinates the listing is located from its address
)
