package org.cqframework.fhir.npm

import kotlinx.io.Buffer
import kotlinx.io.Source
import kotlinx.io.writeString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.LibrarySourceProvider
import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.modelinfo.fhir.CommonLibraryBuilder
import org.cqframework.cql.modelinfo.fhir.CompartmentDefinition
import org.cqframework.cql.modelinfo.fhir.ImplementationGuideInfo
import org.cqframework.cql.modelinfo.fhir.ModelClassResolver
import org.cqframework.cql.modelinfo.fhir.ModelInfoBuilder
import org.cqframework.cql.modelinfo.fhir.ModelInfoClassResolver
import org.cqframework.cql.modelinfo.fhir.ModelInfoSettings
import org.cqframework.cql.modelinfo.fhir.ResolvedClass
import org.cqframework.cql.modelinfo.fhir.SearchParameterDefinition
import org.cqframework.cql.modelinfo.fhir.StructureDefinition
import org.hl7.cql.model.ModelIdentifier
import org.hl7.cql.model.ModelInfoProvider
import org.hl7.cql.model.NamespaceAware
import org.hl7.cql.model.NamespaceInfo
import org.hl7.cql.model.NamespaceManager
import org.hl7.elm.r1.VersionedIdentifier
import org.hl7.elm_modelinfo.r1.ContextInfo
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.fhir.utilities.VersionUtilities
import org.hl7.fhir.utilities.npm.NpmPackage

/**
 * Provides a model, and its Common library, for each IG among [packages], generated from the IG's
 * StructureDefinitions as Derived ModelInfo.
 * - A model is named and versioned by the IG's `cql-modelinfosettings`, else by the IG's name and
 *   the package version. Settings are matched by `modelNamespace` or `modelUrl`: those given as
 *   [settings] first, then those found in any of the packages, if their `modelVersion` is missing
 *   or is the IG package's version.
 * - Models and libraries are only generated: a model or Common library a package publishes, as
 *   `Library/<name>-ModelInfo` or `Library/<name>Common`, is left to [NpmModelInfoProvider] and
 *   [NpmLibrarySourceProvider], as is one that names a model no package here defines, such as the
 *   `USCore 6.1.0-derived` that us-cql-ig publishes.
 * - A profile whose base is in another of [packages] derives from that package's model as
 *   [baseModels] gives it, so that it is built on the model a library will be compiled against:
 *   with [register], the published model when a provider that serves it comes first, else this
 *   provider's. Failing that, it is generated here. A served model must be Derived, requiring the
 *   FHIR model directly or through the models it requires: a flattened model, such as the one
 *   QI-Core 6.0.0 publishes, has types of its own, not FHIR's, and building on it is an error. A
 *   profile whose base is in FHIR core derives from the FHIR model, which comes from [baseModels].
 *   StructureDefinitions without a snapshot get one generated.
 * - When several of [packages] define a base, as two versions of one IG do, the profile derives
 *   from the one its `|version` names, else from the one its package depends on.
 * - The FHIR model comes from [baseModels]. If a FHIR core package (see [isFhirCore]) for its
 *   version is among [packages], and [baseModels] has no model for that version (FHIR 5.0.0, for
 *   one) or [generateFhirModel] is true, the FHIR model is generated from the core package instead,
 *   and the provider serves a FHIRHelpers generated for it.
 * - A model or library asked for without a version is the latest of those that match.
 * - Each model and library is built once. The provider may be shared between threads: one builds at
 *   a time.
 * - A package with no canonical, in its `package.json` or its ImplementationGuide's url, is skipped
 *   with a warning.
 *
 * Register it ahead of the bundled providers, or `using USCore version '6.1.0'` resolves to the
 * bundled model: see [register]. Which of a published and a generated model with the same name and
 * version a library gets is the order the providers are registered in.
 *
 * @param packages the IG packages and the packages they depend on, including FHIR core if any
 *   StructureDefinition lacks a snapshot
 * @param baseModels the models this one builds on, such as FHIR and the models of the packages its
 *   profiles' bases are in, as they will be served
 * @param settings settings for models that no package carries, matched the same way
 * @param generateFhirModel whether the FHIR model is generated from a FHIR core package among
 *   [packages] even when [baseModels] has a published one. Models built on a generated FHIR model
 *   only load with it, since it has classes for FHIR's own profiles.
 */
@Suppress("TooManyFunctions")
class StructureDefinitionModelInfoProvider
@JvmOverloads
constructor(
    private val packages: List<NpmPackage>,
    private val baseModels: (ModelIdentifier) -> ModelInfo?,
    private val settings: List<ModelInfoSettings> = emptyList(),
    private val generateFhirModel: Boolean = false,
) : ModelInfoProvider, LibrarySourceProvider, NamespaceAware {
    private val warningList = LinkedHashSet<String>()
    private val igs: List<IgPackage> by lazy {
        packages
            .filter { it.canonical() != SnapshotGenerator.FHIR_CANONICAL }
            .mapNotNull { npm ->
                val guide = npm.implementationGuide() ?: return@mapNotNull null
                val canonical =
                    npm.canonical()
                        ?: guide["url"]
                            ?.jsonPrimitive
                            ?.contentOrNull
                            ?.substringBefore("/ImplementationGuide/")
                if (canonical == null) {
                    warn("Skipped ${npm.name()}#${npm.version()}: it has no canonical")
                    return@mapNotNull null
                }
                IgPackage(npm, guide["name"]?.jsonPrimitive?.contentOrNull ?: npm.name(), canonical)
            }
    }
    private val snapshots = SnapshotGenerator(packages) { warn(it) }
    private val valueSetNames = ValueSetNames(packages)
    private val models = HashMap<IgPackage, ModelInfo>()
    private val libraries = HashMap<IgPackage, String>()
    private val building = HashSet<IgPackage>()
    private val cores =
        FhirCorePackages(
            packages,
            baseModels,
            generateFhirModel,
            { settings + packageSettings },
            warningList,
        )

    /** Problems found while building models and libraries. */
    val warnings: List<String>
        @Synchronized get() = warningList.toList()

    /** A package that defines a StructureDefinition, with the version it gives it. */
    private class Owner(val npm: NpmPackage, val version: String?)

    /** The packages that define each StructureDefinition, by canonical url. */
    private val owners: Map<String, List<Owner>> by lazy {
        packages
            .flatMap { npm ->
                npm.packageResources("StructureDefinition").mapNotNull { entry ->
                    entry.url?.let { it to Owner(npm, entry.version) }
                }
            }
            .groupBy({ it.first }, { it.second })
    }

    /** The settings found in the packages. */
    private val packageSettings: List<ModelInfoSettings> by lazy {
        packages.flatMap { npm ->
            npm.packageResources("Parameters").mapNotNull { info ->
                val json = npm.read(info)
                runCatching { ModelInfoSettings.fromParametersJson(json) }.getOrNull()
            }
        }
    }

    @Synchronized
    override fun load(modelIdentifier: ModelIdentifier): ModelInfo? =
        if (modelIdentifier.id == FhirBaseModel.NAME) {
            cores.generated(modelIdentifier.version, modelIdentifier.system)?.model
        } else {
            latest(
                    igs.filter {
                        it.matches(
                            modelIdentifier.id,
                            modelIdentifier.version,
                            modelIdentifier.system,
                        )
                    }
                )
                ?.let { modelFor(it) }
        }

    @Synchronized
    override fun getLibrarySource(libraryIdentifier: VersionedIdentifier): Source? {
        val text =
            if (libraryIdentifier.id == FHIR_HELPERS) {
                cores.generated(libraryIdentifier.version, null)?.fhirHelpers
            } else {
                latest(
                        igs.filter {
                            "${it.modelName}Common" == libraryIdentifier.id &&
                                it.matches(
                                    it.modelName,
                                    libraryIdentifier.version,
                                    libraryIdentifier.system,
                                )
                        }
                    )
                    ?.let { commonLibraryFor(it) }
            }
        return text?.let { Buffer().apply { writeString(it) } }
    }

    /** The IG with the latest model version, of those that match a request. */
    private fun latest(matching: List<IgPackage>): IgPackage? =
        matching.maxWithOrNull { a, b ->
            runCatching { VersionUtilities.compareVersions(a.modelVersion, b.modelVersion) }
                .getOrDefault(0)
        }

    /** Registers each IG's package id as a namespace for its canonical, as the CLI does. */
    @Synchronized
    override fun setNamespaceManager(namespaceManager: NamespaceManager) {
        for (ig in igs) {
            if (
                namespaceManager.resolveNamespaceUri(ig.packageId) == null &&
                    namespaceManager.getNamespaceInfoFromUri(ig.canonical) == null
            ) {
                namespaceManager.ensureNamespaceRegistered(
                    NamespaceInfo(ig.packageId, ig.canonical)
                )
            }
        }
    }

    /**
     * The model for the IG, or FHIR core package, whose package has this id, and this version if
     * given: generated, except a FHIR model [baseModels] serves.
     */
    @Synchronized
    @JvmOverloads
    fun modelForPackage(packageId: String, version: String? = null): ModelInfo? =
        cores.forPackage(packageId, version)?.let { cores.model(it.version) }
            ?: igPackage(packageId, version)?.let { modelFor(it) }

    /** FHIRHelpers for the model of the FHIR core package with this id, if it is generated. */
    @Synchronized
    @JvmOverloads
    fun fhirHelpersForPackage(packageId: String, version: String? = null): String? =
        cores.forPackage(packageId, version)?.takeIf { it.isGenerated }?.fhirHelpers

    /**
     * The Common library generated for the IG whose package has this id, and this version if given.
     */
    @Synchronized
    @JvmOverloads
    fun commonLibraryForPackage(packageId: String, version: String? = null): String? =
        igPackage(packageId, version)?.let { commonLibraryFor(it) }

    private fun igPackage(packageId: String, version: String?): IgPackage? =
        igs.firstOrNull {
            it.packageId == packageId && (version == null || it.npm.version() == version)
        }

    private fun warn(message: String) {
        warningList.add(message)
    }

    private fun modelFor(ig: IgPackage): ModelInfo =
        models.getOrPut(ig) {
            require(building.add(ig)) { "Models of ${ig.packageId} depend on each other" }
            try {
                generateModel(ig)
            } finally {
                building.remove(ig)
            }
        }

    private fun generateModel(ig: IgPackage): ModelInfo {
        val builder =
            ModelInfoBuilder(
                ImplementationGuideInfo(ig.igName, ig.packageId, ig.npm.version(), ig.canonical),
                ig.structureDefinitions,
                PackageClassResolver(ig, cores.model(ig.npm.fhirVersion())),
                ig.settings,
                dependencyDefinitions = coreProfiles,
                // For the resources the IG defines: their searches, with includeMetadata, and
                // their relationships to the contexts
                searchParameters =
                    ig.resources("SearchParameter").map { SearchParameterDefinition.fromJson(it) },
                compartments =
                    ig.resources("CompartmentDefinition").map {
                        CompartmentDefinition.fromJson(it)
                    },
                valueSetNames = valueSetNames,
            )
        return builder.build().also { model ->
            builder.warnings.forEach { warn("${model.name} ${model.version}: $it") }
        }
    }

    private fun commonLibraryFor(ig: IgPackage): String =
        libraries.getOrPut(ig) {
            val model = modelFor(ig)
            val builder =
                CommonLibraryBuilder(
                    model,
                    ig.structureDefinitions,
                    ModelInfoClassResolver(listOf(cores.model(ig.npm.fhirVersion()), model)),
                    ig.settings,
                )
            builder.build().also {
                builder.warnings.forEach { warn("${builder.libraryName}: $it") }
            }
        }

    /**
     * FHIR core's own profiles, such as `vitalsigns`, which have no class in the published FHIR
     * models: a profile based on one derives from the class for its type. A generated FHIR model
     * has a class for each.
     */
    private val coreProfiles: List<StructureDefinition> by lazy {
        packages
            .filter { it.canonical() == SnapshotGenerator.FHIR_CANONICAL }
            .flatMap { npm ->
                npm.packageResources("StructureDefinition")
                    .filter { it.derivation == "constraint" && it.type != "Extension" }
                    .map { npm.read(it) }
                    // A few core examples, such as example-composition, have no snapshot
                    .filter { Json.parseToJsonElement(it).jsonObject.containsKey("snapshot") }
                    .map { StructureDefinition.fromJson(it) }
            }
    }

    private fun structureDefinition(json: String): StructureDefinition {
        val obj = Json.parseToJsonElement(json).jsonObject
        return StructureDefinition.fromJson(
            if (obj.containsKey("snapshot")) json else snapshots.fill(json)
        )
    }

    /** An IG package, with the name and version its model gets. */
    private inner class IgPackage(val npm: NpmPackage, val igName: String, val canonical: String) {
        val packageId: String = npm.name()

        /**
         * The settings that name this package. Those found in a package name a release of it:
         * settings for US Core 6.1.0 don't apply to US Core 7.0.0.
         */
        val settings: ModelInfoSettings by lazy {
            val explicit =
                this@StructureDefinitionModelInfoProvider.settings.firstOrNull { names(it) }
            val found = packageSettings.filter { names(it) }
            val matching =
                found.firstOrNull { it.modelVersion == null || it.modelVersion == npm.version() }
            if (explicit == null && matching == null) {
                found.forEach {
                    warn(
                        "Ignored the settings for ${it.modelName} ${it.modelVersion}: " +
                            "$packageId is version ${npm.version()}"
                    )
                }
            }
            explicit ?: matching ?: ModelInfoSettings()
        }

        private fun names(settings: ModelInfoSettings): Boolean =
            settings.modelNamespace == packageId || settings.modelUrl == canonical

        val modelName: String
            get() = settings.modelName ?: igName

        val modelVersion: String
            get() = settings.modelVersion ?: npm.version()

        /** The package's own resources of [type], as JSON. */
        fun resources(type: String): List<JsonObject> =
            npm.packageResources(type).map { Json.parseToJsonElement(npm.read(it)).jsonObject }

        val structureDefinitions: List<StructureDefinition> by lazy {
            npm.packageResources("StructureDefinition").map { structureDefinition(npm.read(it)) }
        }

        fun matches(name: String?, version: String?, system: String?): Boolean =
            name == modelName &&
                (version == null || version == modelVersion) &&
                (system == null || system == canonical || system == settings.modelUrl)
    }

    /**
     * Resolves classes in the FHIR model and in the models of the other packages, loading a
     * package's model when one of its StructureDefinitions is first named: the one [baseModels]
     * serves for it, else the one generated here.
     */
    private inner class PackageClassResolver(
        private val ig: IgPackage,
        private val fhir: ModelInfo,
    ) : ModelClassResolver {
        private val loaded = mutableListOf(fhir)
        private var resolver = ModelInfoClassResolver(loaded.toList())

        override fun resolveCanonical(url: String): ResolvedClass? =
            resolver.resolveCanonical(url) ?: loadOwner(url)?.resolveCanonical(url)

        override fun resolveClass(qualifiedName: String): ResolvedClass? =
            resolver.resolveClass(qualifiedName)

        override fun contexts(): List<ContextInfo> = resolver.contexts()

        @Suppress("ReturnCount")
        private fun loadOwner(url: String): ModelInfoClassResolver? {
            val owner = ownerOf(url) ?: return null
            val dependency = igs.firstOrNull { it.npm === owner && it !== ig } ?: return null
            if (dependency in building) return null
            // By name and version, as the model's requiredModelInfo will name it
            val served =
                baseModels(ModelIdentifier(dependency.modelName, version = dependency.modelVersion))
                    ?.takeIf {
                        it.name == dependency.modelName && it.version == dependency.modelVersion
                    }
            check(served == null || isDerived(served, HashSet())) {
                "${ig.packageId}#${ig.npm.version()} can't be built on ${served!!.name} " +
                    "${served.version}, the model served for ${dependency.packageId}#" +
                    "${dependency.npm.version()}: it is not Derived from ${fhir.name} " +
                    "${fhir.version}, so its types are not that model's (it is flattened, or " +
                    "built on another version of FHIR) and a Derived model can't be built on it"
            }
            val model = served ?: modelFor(dependency)
            if (loaded.none { it.name == model.name }) {
                loaded.add(model)
                resolver = ModelInfoClassResolver(loaded.toList())
            }
            return resolver
        }

        /**
         * True if [model] requires the FHIR model, of its version, directly or through the models
         * it requires, as [baseModels] serves them. A model that requires another version of FHIR
         * is not Derived from this one.
         */
        private fun isDerived(model: ModelInfo, seen: MutableSet<String>): Boolean {
            val required =
                model.requiredModelInfo.mapNotNull { it.name?.let { n -> n to it.version } }
            return required.any { it.first == fhir.name && it.second == fhir.version } ||
                required
                    .filter { (name, _) -> name != SYSTEM && name != fhir.name && seen.add(name) }
                    .any { (name, version) ->
                        baseModels(ModelIdentifier(name, version = version))?.let {
                            isDerived(it, seen)
                        } == true
                    }
        }

        /**
         * The package that defines the StructureDefinition at [url], which may end in `|version`.
         * Of several, the IG's own, else the one with that version, else the one the IG depends on,
         * else the first, with a warning.
         */
        @Suppress("ReturnCount")
        private fun ownerOf(url: String): NpmPackage? {
            val candidates = owners[url.substringBefore('|')].orEmpty()
            if (candidates.size <= 1) return candidates.singleOrNull()?.npm
            candidates
                .firstOrNull { it.npm === ig.npm }
                ?.let {
                    return it.npm
                }
            val version = url.substringAfter('|', "").ifEmpty { null }
            if (version != null) {
                candidates
                    .firstOrNull { it.version == version }
                    ?.let {
                        return it.npm
                    }
            }
            val dependencies = ig.npm.dependencies().toSet()
            candidates
                .firstOrNull { "${it.npm.name()}#${it.npm.version()}" in dependencies }
                ?.let {
                    return it.npm
                }
            val first = candidates.first().npm
            warn(
                "${ig.packageId}#${ig.npm.version()}: ${url.substringBefore('|')} is defined in " +
                    candidates.joinToString { "${it.npm.name()}#${it.npm.version()}" } +
                    "; used ${first.name()}#${first.version()}"
            )
            return first
        }
    }

    companion object {
        private const val FHIR_HELPERS = "FHIRHelpers"
        private const val SYSTEM = "System"

        /**
         * Registers a provider with [modelManager] ahead of the providers registered so far, the
         * bundled ones included, and with [libraryManager], if given, for the Common libraries. To
         * prefer the models and libraries packages publish, register an [NpmModelInfoProvider] with
         * priority, and an [NpmLibrarySourceProvider], after it.
         */
        @JvmStatic
        @JvmOverloads
        @Suppress("LongParameterList")
        fun register(
            modelManager: ModelManager,
            packages: List<NpmPackage>,
            libraryManager: LibraryManager? = null,
            settings: List<ModelInfoSettings> = emptyList(),
            generateFhirModel: Boolean = false,
        ): StructureDefinitionModelInfoProvider {
            val provider =
                StructureDefinitionModelInfoProvider(
                    packages,
                    { id ->
                        runCatching { modelManager.modelInfoLoader.getModelInfo(id) }.getOrNull()
                    },
                    settings,
                    generateFhirModel,
                )
            modelManager.modelInfoLoader.registerModelInfoProvider(provider, true)
            libraryManager?.librarySourceLoader?.registerProvider(provider)
            return provider
        }
    }
}

/** A resource in a package's index: enough to find it, and to tell what it defines. */
internal class IndexEntry(
    val filename: String,
    val url: String?,
    val version: String?,
    val derivation: String?,
    val type: String?,
)

/**
 * The resources of this type in the package's own `package` folder, from its index. Examples are
 * left out: the Using CQL IG's examples include model info settings for QI-Core 7.0.0, for one.
 */
internal fun NpmPackage.packageResources(resourceType: String): List<IndexEntry> =
    getFolders()["package"]
        ?.index()
        ?.getJsonObjects("files")
        .orEmpty()
        .filter { it.asString("resourceType") == resourceType }
        .map {
            IndexEntry(
                it.asString("filename"),
                it.asString("url"),
                it.asString("version"),
                it.asString("derivation"),
                it.asString("type"),
            )
        }

/**
 * The `name` of each ValueSet in [packages], by canonical url: the first package's, where several
 * define one. A ValueSet is read when its name is first asked for.
 */
internal class ValueSetNames(packages: List<NpmPackage>) : (String) -> String? {
    private val entries: Map<String, Pair<NpmPackage, IndexEntry>> by lazy {
        val byUrl = LinkedHashMap<String, Pair<NpmPackage, IndexEntry>>()
        for (npm in packages) {
            for (entry in npm.packageResources("ValueSet")) {
                entry.url?.let { byUrl.putIfAbsent(it, npm to entry) }
            }
        }
        byUrl
    }
    private val names = HashMap<String, String?>()

    @Synchronized
    override fun invoke(url: String): String? =
        if (url in names) names[url]
        else {
            val name =
                entries[url]?.let { (npm, entry) ->
                    Json.parseToJsonElement(npm.read(entry))
                        .jsonObject["name"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                }
            names[url] = name
            name
        }
}

internal fun NpmPackage.read(entry: IndexEntry): String =
    load("package", entry.filename).use { it.readBytes().decodeToString() }

private fun NpmPackage.implementationGuide(): JsonObject? =
    packageResources("ImplementationGuide").firstOrNull()?.let {
        Json.parseToJsonElement(read(it)).jsonObject
    }
