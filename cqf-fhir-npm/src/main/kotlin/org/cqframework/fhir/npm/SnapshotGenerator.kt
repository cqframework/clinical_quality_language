package org.cqframework.fhir.npm

import org.hl7.fhir.convertors.factory.VersionConvertorFactory_40_50
import org.hl7.fhir.convertors.loaders.loaderR5.NullLoaderKnowledgeProviderR5
import org.hl7.fhir.convertors.loaders.loaderR5.R4ToR5Loader
import org.hl7.fhir.r5.conformance.profile.ProfileUtilities
import org.hl7.fhir.r5.context.SimpleWorkerContext
import org.hl7.fhir.r5.model.StructureDefinition
import org.hl7.fhir.utilities.npm.NpmPackage
import org.hl7.fhir.utilities.validation.ValidationMessage

/**
 * Fills in the snapshot of an R4 StructureDefinition that only has a differential, using HAPI's
 * snapshot generator over [packages]. The core package must be among them. Loading the packages
 * into a worker context is slow, so it happens on first use. Errors the generator reports for a
 * snapshot it still produces go to [warn].
 */
internal class SnapshotGenerator(
    private val packages: List<NpmPackage>,
    private val warn: (String) -> Unit = {},
) {
    private val context: SimpleWorkerContext by lazy {
        val core =
            requireNotNull(packages.firstOrNull { it.canonical() == FHIR_CANONICAL }) {
                "Generating a snapshot needs the FHIR core package"
            }
        val context =
            SimpleWorkerContext.SimpleWorkerContextBuilder()
                .withAllowLoadingDuplicates(true)
                .fromPackage(core, loader(core), true)
        for (npm in packages) {
            if (npm !== core) context.loadFromPackage(npm, loader(npm))
        }
        context
    }

    private fun loader(npm: NpmPackage) =
        R4ToR5Loader(
            setOf("StructureDefinition", "CodeSystem", "ValueSet"),
            NullLoaderKnowledgeProviderR5(),
            npm.version(),
        )

    /** [json], an R4 StructureDefinition, with its snapshot generated, as R4 JSON. */
    fun fill(json: String): String {
        val r4 =
            org.hl7.fhir.r4.formats.JsonParser().parse(json)
                as org.hl7.fhir.r4.model.StructureDefinition
        val sd = VersionConvertorFactory_40_50.convertResource(r4) as StructureDefinition
        withSnapshot(sd, HashSet())
        val filled = VersionConvertorFactory_40_50.convertResource(sd)
        return org.hl7.fhir.r4.formats.JsonParser().composeString(filled)
    }

    /** Generates [sd]'s snapshot, and first its base's if that has none either. */
    private fun withSnapshot(sd: StructureDefinition, visiting: MutableSet<String>) {
        if (sd.hasSnapshot()) return
        require(visiting.add(sd.url)) { "Circular baseDefinition at ${sd.url}" }
        val base =
            requireNotNull(
                context.fetchResource(StructureDefinition::class.java, sd.baseDefinition)
            ) {
                "Can't generate a snapshot for ${sd.url}: base ${sd.baseDefinition} not found"
            }
        withSnapshot(base, visiting)
        val messages = ArrayList<ValidationMessage>()
        ProfileUtilities(context, messages, null).generateSnapshot(base, sd, sd.url, null, sd.name)
        val errors = messages.filter { it.level == ValidationMessage.IssueSeverity.ERROR }
        require(sd.hasSnapshot()) {
            "Snapshot generation failed for ${sd.url}: ${errors.joinToString { it.message }}"
        }
        errors.forEach { warn("Snapshot of ${sd.url}: ${it.message}") }
    }

    companion object {
        const val FHIR_CANONICAL = "http://hl7.org/fhir"
    }
}
