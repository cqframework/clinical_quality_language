package org.cqframework.fhir.npm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.cqframework.cql.modelinfo.fhir.CompartmentDefinition
import org.cqframework.cql.modelinfo.fhir.ImplementationGuideInfo
import org.cqframework.cql.modelinfo.fhir.ModelInfoBuilder
import org.cqframework.cql.modelinfo.fhir.ModelInfoClassResolver
import org.cqframework.cql.modelinfo.fhir.ModelInfoSettings
import org.cqframework.cql.modelinfo.fhir.SearchParameterDefinition
import org.cqframework.cql.modelinfo.fhir.StructureDefinition
import org.hl7.fhir.utilities.npm.NpmPackage

/** Builds the base FHIR model from a FHIR core package, such as `hl7.fhir.r4.core`. */
object FhirBaseModel {
    const val NAME = "FHIR"

    /**
     * A builder for [core]'s model. The model is named `FHIR` and versioned by the package, unless
     * [settings] say otherwise; the Using CQL IG publishes settings for FHIR 4.0.1.
     */
    @JvmStatic
    @JvmOverloads
    fun builder(
        core: NpmPackage,
        settings: ModelInfoSettings = ModelInfoSettings(),
    ): ModelInfoBuilder {
        require(core.canonical() == SnapshotGenerator.FHIR_CANONICAL) {
            "${core.name()} is not a FHIR core package"
        }
        fun resources(type: String, include: (IndexEntry) -> Boolean = { true }) =
            core.packageResources(type).filter(include).map {
                Json.parseToJsonElement(core.read(it)).jsonObject
            }
        return ModelInfoBuilder(
            ImplementationGuideInfo(NAME, core.name(), core.version(), core.canonical()),
            // Extensions get no class, and a few of R4's are written in an older form. A few
            // examples, such as example-composition, have no snapshot; none of them gets a class.
            resources("StructureDefinition") {
                    it.type != "Extension" || it.derivation != "constraint"
                }
                .filter { "snapshot" in it }
                .map { StructureDefinition.fromJson(it) },
            ModelInfoClassResolver(emptyList()),
            settings,
            searchParameters =
                resources("SearchParameter").map { SearchParameterDefinition.fromJson(it) },
            compartments =
                resources("CompartmentDefinition").map { CompartmentDefinition.fromJson(it) },
            valueSetNames = ValueSetNames(listOf(core)),
        )
    }
}
