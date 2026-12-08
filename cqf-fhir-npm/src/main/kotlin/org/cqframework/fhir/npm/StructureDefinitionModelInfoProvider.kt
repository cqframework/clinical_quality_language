package org.cqframework.fhir.npm

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Base64
import kotlinx.io.Buffer
import kotlinx.io.Source
import kotlinx.io.writeString
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.LibrarySourceProvider
import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.modelinfo.fhir.CommonLibraryBuilder
import org.cqframework.cql.modelinfo.fhir.ImplementationGuideInfo
import org.cqframework.cql.modelinfo.fhir.ModelClassResolver
import org.cqframework.cql.modelinfo.fhir.ModelInfoBuilder
import org.cqframework.cql.modelinfo.fhir.ModelInfoClassResolver
import org.cqframework.cql.modelinfo.fhir.ModelInfoSettings
import org.cqframework.cql.modelinfo.fhir.ResolvedClass
import org.cqframework.cql.modelinfo.fhir.StructureDefinition
import org.hl7.cql.model.ModelIdentifier
import org.hl7.cql.model.ModelInfoProvider
import org.hl7.cql.model.NamespaceAware
import org.hl7.cql.model.NamespaceInfo
import org.hl7.cql.model.NamespaceManager
import org.hl7.elm.r1.VersionedIdentifier
import org.hl7.elm_modelinfo.r1.ContextInfo
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.elm_modelinfo.r1.serializing.parseModelInfoXml
import org.hl7.fhir.utilities.npm.NpmPackage

/**
 * Provides a model, and its Common library, for each IG among [packages], generated from the IG's
 * StructureDefinitions as Derived ModelInfo.
 * - A model is named and versioned by the IG's `cql-modelinfosettings` (found in any of the
 *   packages, by `modelNamespace` or `modelUrl`), else by the IG's name and the package version.
 * - A model or Common library the package publishes, as `Library/<name>-ModelInfo` or
 *   `Library/<name>Common`, is used instead of generating one.
 * - A profile whose base is in another of [packages] derives from that package's model, which is
 *   built the same way; one whose base is in FHIR core derives from the FHIR model.
 *   StructureDefinitions without a snapshot get one generated.
 * - The FHIR model comes from [baseModels]. If a FHIR core package for its version is among
 *   [packages], and [baseModels] has no model for that version (FHIR 5.0.0, for one) or
 *   [usePublished] is false, the FHIR model is generated from the core package instead, and the
 *   provider serves a FHIRHelpers generated for it.
 * - Each model and library is built once.
 *
 * Register it ahead of the bundled providers, or `using USCore version '6.1.0'` resolves to the
 * bundled model: see [register].
 *
 * @param packages the IG packages and the packages they depend on, including FHIR core if any
 *   StructureDefinition lacks a snapshot
 * @param baseModels the models this one builds on that no package provides, such as FHIR
 * @param settings settings for models that no package carries, matched the same way
 * @param usePublished whether a model or Common library a package publishes is used instead of
 *   generating one. QI-Core 6.0.0, for example, publishes its flattened model, which libraries
 *   written for Derived ModelInfo can't compile against.
 */
class StructureDefinitionModelInfoProvider
@JvmOverloads
constructor(
    private val packages: List<NpmPackage>,
    private val baseModels: (ModelIdentifier) -> ModelInfo?,
    private val settings: List<ModelInfoSettings> = emptyList(),
    private val usePublished: Boolean = true,
) : ModelInfoProvider, LibrarySourceProvider, NamespaceAware {
    private val igs: List<IgPackage> by lazy {
        packages
            .filter { it.canonical() != SnapshotGenerator.FHIR_CANONICAL }
            .mapNotNull { npm ->
                npm.implementationGuide()?.let { IgPackage(npm, it.get("name").asString) }
            }
    }
    private val snapshots = SnapshotGenerator(packages)
    private val models = HashMap<IgPackage, ModelInfo>()
    private val libraries = HashMap<IgPackage, String>()
    private val building = HashSet<IgPackage>()
    private val warningList = ArrayList<String>()
    private val cores =
        FhirCorePackages(packages, baseModels, usePublished, { packageSettings }, warningList)

    /** Problems found while building models and libraries. */
    val warnings: List<String>
        get() = warningList

    /** Package that defines each StructureDefinition, by canonical url. */
    private val owners: Map<String, NpmPackage> by lazy {
        packages
            .flatMap { npm ->
                npm.packageResources("StructureDefinition").mapNotNull { entry ->
                    entry.url?.let { it to npm }
                }
            }
            .toMap()
    }

    /** The settings that name this package, by `modelNamespace` or `modelUrl`. */
    private val packageSettings: List<ModelInfoSettings> by lazy {
        settings +
            packages.flatMap { npm ->
                npm.packageResources("Parameters").mapNotNull { info ->
                    val json = npm.read(info)
                    runCatching { ModelInfoSettings.fromParametersJson(json) }.getOrNull()
                }
            }
    }

    override fun load(modelIdentifier: ModelIdentifier): ModelInfo? =
        if (modelIdentifier.id == FhirBaseModel.NAME) {
            cores.generated(modelIdentifier.version, modelIdentifier.system)?.model
        } else {
            igs.firstOrNull {
                    it.matches(modelIdentifier.id, modelIdentifier.version, modelIdentifier.system)
                }
                ?.let { modelFor(it) }
        }

    override fun getLibrarySource(libraryIdentifier: VersionedIdentifier): Source? {
        val text =
            if (libraryIdentifier.id == FHIR_HELPERS) {
                cores.generated(libraryIdentifier.version, null)?.fhirHelpers
            } else {
                igs.firstOrNull {
                        "${it.modelName}Common" == libraryIdentifier.id &&
                            it.matches(
                                it.modelName,
                                libraryIdentifier.version,
                                libraryIdentifier.system,
                            )
                    }
                    ?.let { commonLibraryFor(it) }
            }
        return text?.let { Buffer().apply { writeString(it) } }
    }

    /** Registers each IG's package id as a namespace for its canonical, as the CLI does. */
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
     * The model for the IG, or FHIR core package, whose package has this id, generated or
     * published.
     */
    fun modelForPackage(packageId: String): ModelInfo? =
        cores.forPackage(packageId)?.let { cores.model(it.version) }
            ?: igs.firstOrNull { it.packageId == packageId }?.let { modelFor(it) }

    /** FHIRHelpers for the model of the FHIR core package with this id, if it is generated. */
    fun fhirHelpersForPackage(packageId: String): String? =
        cores.forPackage(packageId)?.takeIf { it.isGenerated }?.fhirHelpers

    /** The Common library source for the IG whose package has this id, generated or published. */
    fun commonLibraryForPackage(packageId: String): String? =
        igs.firstOrNull { it.packageId == packageId }?.let { commonLibraryFor(it) }

    private fun modelFor(ig: IgPackage): ModelInfo =
        models.getOrPut(ig) {
            require(building.add(ig)) { "Models of ${ig.packageId} depend on each other" }
            try {
                (if (usePublished) ig.publishedModel() else null) ?: generateModel(ig)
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
            )
        return builder.build().also { model ->
            warningList.addAll(builder.warnings.map { "${model.name} ${model.version}: $it" })
        }
    }

    private fun commonLibraryFor(ig: IgPackage): String =
        libraries.getOrPut(ig) {
            (if (usePublished) ig.publishedLibrary("${ig.modelName}Common") else null)
                ?: run {
                    val model = modelFor(ig)
                    val builder =
                        CommonLibraryBuilder(
                            model,
                            ig.structureDefinitions,
                            ModelInfoClassResolver(
                                listOf(cores.model(ig.npm.fhirVersion()), model)
                            ),
                            ig.settings,
                        )
                    builder.build().also {
                        warningList.addAll(builder.warnings.map { "${builder.libraryName}: $it" })
                    }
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
                    .filter { JsonParser.parseString(it).asJsonObject.has("snapshot") }
                    .map { StructureDefinition.fromJson(it) }
            }
    }

    private fun structureDefinition(json: String): StructureDefinition {
        val obj = JsonParser.parseString(json).asJsonObject
        return StructureDefinition.fromJson(if (obj.has("snapshot")) json else snapshots.fill(json))
    }

    /** An IG package, with the name and version its model gets. */
    private inner class IgPackage(val npm: NpmPackage, val igName: String) {
        val packageId: String = npm.name()
        val canonical: String = npm.canonical()

        val settings: ModelInfoSettings by lazy {
            packageSettings.firstOrNull {
                it.modelNamespace == packageId || it.modelUrl == canonical
            } ?: ModelInfoSettings()
        }
        val modelName: String
            get() = settings.modelName ?: igName

        val modelVersion: String
            get() = settings.modelVersion ?: npm.version()

        val structureDefinitions: List<StructureDefinition> by lazy {
            npm.packageResources("StructureDefinition").map { structureDefinition(npm.read(it)) }
        }

        fun matches(name: String?, version: String?, system: String?): Boolean =
            name == modelName &&
                (version == null || version == modelVersion) &&
                (system == null || system == canonical || system == settings.modelUrl)

        fun publishedModel(): ModelInfo? =
            npm.libraryContent("$canonical/Library/$modelName-ModelInfo", "application/xml")?.let {
                parseModelInfoXml(it)
            }

        fun publishedLibrary(name: String): String? =
            npm.libraryContent("$canonical/Library/$name", "text/cql")
    }

    /**
     * Resolves classes in the FHIR model and in the models of the other packages, building a
     * package's model when one of its StructureDefinitions is first named.
     */
    private inner class PackageClassResolver(private val ig: IgPackage, fhir: ModelInfo) :
        ModelClassResolver {
        private val loaded = mutableListOf(fhir)
        private var resolver = ModelInfoClassResolver(loaded.toList())

        override fun resolveCanonical(url: String): ResolvedClass? =
            resolver.resolveCanonical(url)
                ?: loadOwner(url.substringBefore('|'))?.resolveCanonical(url)

        override fun resolveClass(qualifiedName: String): ResolvedClass? =
            resolver.resolveClass(qualifiedName)

        override fun contexts(): List<ContextInfo> = resolver.contexts()

        @Suppress("ReturnCount")
        private fun loadOwner(url: String): ModelInfoClassResolver? {
            val owner = owners[url] ?: return null
            val dependency = igs.firstOrNull { it.npm === owner && it !== ig } ?: return null
            if (dependency in building) return null
            val model = modelFor(dependency)
            if (loaded.none { it.name == model.name }) {
                loaded.add(model)
                resolver = ModelInfoClassResolver(loaded.toList())
            }
            return resolver
        }
    }

    companion object {
        private const val FHIR_HELPERS = "FHIRHelpers"

        /**
         * Registers [provider] with [modelManager] ahead of the bundled providers, and with
         * [libraryManager], if given, for the Common libraries.
         */
        @JvmStatic
        @JvmOverloads
        fun register(
            modelManager: ModelManager,
            packages: List<NpmPackage>,
            libraryManager: LibraryManager? = null,
            settings: List<ModelInfoSettings> = emptyList(),
            usePublished: Boolean = true,
        ): StructureDefinitionModelInfoProvider {
            val provider =
                StructureDefinitionModelInfoProvider(
                    packages,
                    { id ->
                        runCatching { modelManager.modelInfoLoader.getModelInfo(id) }.getOrNull()
                    },
                    settings,
                    usePublished,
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
                it.asString("derivation"),
                it.asString("type"),
            )
        }

internal fun NpmPackage.read(entry: IndexEntry): String =
    load("package", entry.filename).use { it.readBytes().decodeToString() }

private fun NpmPackage.implementationGuide(): JsonObject? =
    packageResources("ImplementationGuide").firstOrNull()?.let {
        JsonParser.parseString(read(it)).asJsonObject
    }

/** The content of this type of the package's Library with this url, decoded. */
internal fun NpmPackage.libraryContent(url: String, contentType: String): String? =
    packageResources("Library")
        .firstOrNull { it.url == url }
        ?.let { JsonParser.parseString(read(it)).asJsonObject.getAsJsonArray("content") }
        ?.map { it.asJsonObject }
        ?.firstOrNull { it.get("contentType")?.asString == contentType && it.has("data") }
        ?.let { Base64.getDecoder().decode(it.get("data").asString).decodeToString() }
