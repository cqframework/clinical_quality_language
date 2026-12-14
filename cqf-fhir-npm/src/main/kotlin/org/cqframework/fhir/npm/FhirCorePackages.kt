package org.cqframework.fhir.npm

import org.cqframework.cql.modelinfo.fhir.FhirHelpersBuilder
import org.cqframework.cql.modelinfo.fhir.ModelInfoSettings
import org.hl7.cql.model.ModelIdentifier
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.fhir.utilities.npm.NpmPackage

/**
 * The FHIR core packages among a provider's packages, and the FHIR model for each version.
 *
 * The FHIR model for a version is the published one, from [baseModels], unless a core package for
 * that version is loaded and either [baseModels] has no model for it (FHIR 5.0.0, for one) or
 * [generate] is true. Then the model is generated from the core package, with a FHIRHelpers
 * generated for it.
 *
 * A core package is one such as `hl7.fhir.r4.core` (see [isFhirCore]): other packages share its
 * canonical, such as `hl7.fhir.r4.examples`.
 *
 * Not thread-safe: the provider calls it from its synchronized methods only.
 */
internal class FhirCorePackages(
    packages: List<NpmPackage>,
    private val baseModels: (ModelIdentifier) -> ModelInfo?,
    private val generate: Boolean,
    /** The settings the provider has; those whose `modelUrl` is FHIR's apply here. */
    private val settings: () -> List<ModelInfoSettings>,
    private val warnings: MutableCollection<String>,
) {
    /** The core packages, by FHIR version. */
    private val cores: Map<String, Core> =
        packages
            .filter { it.isFhirCore() }
            .groupBy { it.version() }
            .mapValues { (version, found) ->
                if (found.size > 1) {
                    warnings +=
                        "FHIR $version: ${found.joinToString { it.name() }} are all core " +
                            "packages; using ${found[0].name()}"
                }
                Core(found[0])
            }

    /** The versions whose published model is being asked of [baseModels]. */
    private val askingBase = HashSet<String>()

    /**
     * The core package whose model is generated for this version (or the only one, if none is
     * given) and system, if given.
     */
    fun generated(version: String?, system: String?): Core? {
        if (system != null && system != SnapshotGenerator.FHIR_CANONICAL) return null
        val core = if (version == null) cores.values.singleOrNull() else cores[version]
        return core?.takeIf { it.isGenerated }
    }

    /** The core package with this id, and this version if given. */
    fun forPackage(packageId: String, version: String? = null): Core? =
        cores.values.firstOrNull {
            it.npm.name() == packageId && (version == null || it.version == version)
        }

    /** The FHIR model for this version: published, or generated from its core package. */
    fun model(version: String): ModelInfo {
        cores[version]
            ?.takeIf { it.isGenerated }
            ?.let {
                return it.model
            }
        return requireNotNull(published(version)) { "No FHIR $version model" }
    }

    /**
     * The published FHIR model for this version, from [baseModels]. The provider is one of the
     * providers [baseModels] asks, so while it asks, the provider has no FHIR model to offer.
     */
    private fun published(version: String): ModelInfo? {
        if (!askingBase.add(version)) return null
        return try {
            baseModels(ModelIdentifier(FhirBaseModel.NAME, version = version))
        } finally {
            askingBase.remove(version)
        }
    }

    /** A FHIR core package, with its model and FHIRHelpers, generated on first use. */
    inner class Core(val npm: NpmPackage) {
        val version: String = npm.version()

        private val generates: Boolean by lazy { generate || published(version) == null }

        /** Whether this package's model is generated, rather than published. */
        val isGenerated: Boolean
            get() = version !in askingBase && generates

        /**
         * The settings for this version: those whose `modelVersion`, if any, is this one. Failing
         * those, the latest settings for another version of FHIR are carried forward, without their
         * version: the Using CQL IG publishes settings for FHIR 4.0.1 only, and most of what they
         * configure, such as each resource's primary code path, holds in later versions.
         */
        private val settings: ModelInfoSettings by lazy {
            val fhir = settings().filter { it.modelUrl == SnapshotGenerator.FHIR_CANONICAL }
            fhir.firstOrNull { it.modelVersion == null || it.modelVersion == version }
                ?: fhir
                    .maxWithOrNull(compareBy(VERSION_ORDER) { it.modelVersion!! })
                    ?.also {
                        warnings +=
                            "FHIR $version: no settings for this version; using those for " +
                                "FHIR ${it.modelVersion}"
                    }
                    ?.copy(modelVersion = null)
                ?: ModelInfoSettings()
        }

        val model: ModelInfo by lazy {
            val builder = FhirBaseModel.builder(npm, settings)
            builder.build().also { model ->
                warnings.addAll(builder.warnings.map { "${model.name} ${model.version}: $it" })
            }
        }

        val fhirHelpers: String by lazy { FhirHelpersBuilder(model).build() }
    }

    private companion object {

        /** Orders versions such as `4.0.1` and `5.0.0` by their numbers. */
        val VERSION_ORDER: Comparator<String> = Comparator { a, b ->
            val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
            val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
            (0 until maxOf(x.size, y.size))
                .map { (x.getOrNull(it) ?: 0).compareTo(y.getOrNull(it) ?: 0) }
                .firstOrNull { it != 0 } ?: 0
        }
    }
}

private val CORE_NAME = Regex("""hl7\.fhir\.r\d+b?\.core""")

/** The package types of FHIR core packages: R4's is `fhir.core`, R5's `Core`. */
private val CORE_TYPES = setOf("fhir.core", "Core")

/**
 * Whether this is a FHIR core package, such as `hl7.fhir.r4.core`: by its type, or by its name.
 * Other packages, such as `hl7.fhir.r4.examples`, share its canonical.
 */
fun NpmPackage.isFhirCore(): Boolean =
    canonical() == SnapshotGenerator.FHIR_CANONICAL &&
        (type() in CORE_TYPES || CORE_NAME.matches(name()))
