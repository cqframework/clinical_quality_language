package org.cqframework.cql.modelinfo.fhir

import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ClassInfoElement
import org.hl7.elm_modelinfo.r1.ContextInfo
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.elm_modelinfo.r1.ModelSpecifier
import org.hl7.elm_modelinfo.r1.NamedTypeSpecifier

/** The parts of an ImplementationGuide that name and version its model. */
data class ImplementationGuideInfo(
    /** `ImplementationGuide.name`, e.g. `USCore`. */
    val name: String,
    /** The package id, e.g. `hl7.fhir.us.core`. */
    val packageId: String,
    /** The package version, e.g. `6.1.0`. */
    val version: String,
    /** The IG's canonical base, e.g. `http://hl7.org/fhir/us/core`. */
    val canonical: String,
)

/**
 * Builds a Derived ModelInfo from an IG's StructureDefinitions, following the Using CQL with FHIR
 * IG's rules:
 * - one class per profile and complex type the IG defines (extensions get none: they are reached
 *   through the model's Common library);
 * - each class derives from the class of its `baseDefinition`, in this model or one it requires;
 * - element types stay the types of the model the IG builds on (FHIR), so FHIRHelpers conversions
 *   apply;
 * - each backbone element gets a class named for its profile and path, e.g.
 *   `BloodPressureProfile.Component`.
 *
 * Models the IG builds on are reached through [resolver]; each one that supplies a type becomes a
 * `requiredModelInfo` entry.
 */
@Suppress("TooManyFunctions")
class ModelInfoBuilder(
    private val ig: ImplementationGuideInfo,
    structureDefinitions: List<StructureDefinition>,
    private val resolver: ModelClassResolver,
    private val settings: ModelInfoSettings = ModelInfoSettings(),
    /**
     * StructureDefinitions from the packages this IG depends on. They are read only to walk past a
     * profile that has no class of its own (such as FHIR's `vitalsigns`) to the one it derives
     * from.
     */
    dependencyDefinitions: List<StructureDefinition> = emptyList(),
) {
    private val modelName = settings.modelName ?: ig.name
    private val model =
        ModelInfo().also {
            it.name = modelName
            it.version = settings.modelVersion ?: ig.version
            it.url = settings.modelUrl ?: ig.canonical
        }

    private val definitions = structureDefinitions.associateBy { it.url }
    private val dependencies = dependencyDefinitions.associateBy { it.url }
    private val classes = LinkedHashMap<String, ClassInfo>()
    private val classesByUrl = HashMap<String, ClassInfo>()
    private val inProgress = HashSet<String>()
    private val requiredModels = LinkedHashMap<String, ModelSpecifier>()

    /** Backbone classes `emitChangedOnly` dropped, with the inherited type that stands in. */
    private val droppedBackbones = HashMap<String, ElementType>()

    /** Problems the builder worked around, such as a setting that names no element. */
    val warnings: MutableList<String> = ArrayList()

    /** This model's classes as the builder builds them, ahead of the models it builds on. */
    private val local =
        object : ModelClassResolver {
            override fun resolveCanonical(url: String): ResolvedClass? {
                val sd = definitions[url.substringBefore('|')]
                if (sd == null || !isIncluded(sd)) return resolver.resolveCanonical(url)
                return ResolvedClass(model, buildClass(sd))
            }

            override fun resolveClass(qualifiedName: String): ResolvedClass? =
                if (qualifiedName.startsWith("$modelName.")) {
                    classes[qualifiedName.removePrefix("$modelName.")]?.let {
                        ResolvedClass(model, it)
                    }
                } else resolver.resolveClass(qualifiedName)

            override fun contexts(): List<ContextInfo> = resolver.contexts()
        }

    private var built = false

    /** Builds the model. A builder builds one model, once. */
    fun build(): ModelInfo {
        check(!built) { "This builder has already built $modelName" }
        built = true
        for (sd in definitions.values) {
            if (isIncluded(sd)) buildClass(sd)
        }
        replaceDroppedBackbones()
        model.typeInfo = classes.values.sortedBy { it.name }.toMutableList()
        model.targetUrl =
            settings.targetUrl ?: resolver.resolveCanonical(FHIR_RESOURCE)?.model?.url ?: FHIR_URL
        model.targetQualifier = settings.targetQualifier ?: modelName.lowercase()
        model.contextInfo = buildContexts().toMutableList()
        model.patientClassName =
            settings.patientClassName
                ?: model.contextInfo.firstOrNull { it.name == PATIENT }?.contextType?.name
        if (model.patientClassName != null) {
            model.patientBirthDatePropertyName =
                settings.patientBirthDatePropertyName ?: DEFAULT_BIRTH_DATE_PROPERTY
        }
        model.requiredModelInfo =
            (listOf(ModelSpecifier().withName("System").withVersion(SYSTEM_VERSION)) +
                    requiredModels.values)
                .toMutableList()
        return model
    }

    private fun profileSettings(sd: StructureDefinition): ProfileSettings? =
        settings.profiles[sd.url]

    private fun isIncluded(sd: StructureDefinition): Boolean {
        val explicit =
            profileSettings(sd)?.isIncluded ?: sd.modelInfoExtensions["isIncluded"]?.asBoolean()
        if (explicit == false) return false
        return when {
            sd.kind == "logical" -> false
            sd.isExtension -> false
            sd.derivation == "constraint" -> true
            sd.kind == "complex-type" -> true
            else -> false
        }
    }

    /** The class's name: the StructureDefinition's name, without the model-name prefix. */
    private fun className(sd: StructureDefinition): String {
        val name = sd.name.filter { it.isLetterOrDigit() }
        val stripped = name.removePrefix(modelName)
        return if (stripped.isNotEmpty() && stripped.first().isLetter()) stripped else name
    }

    private fun buildClass(sd: StructureDefinition): ClassInfo {
        classesByUrl[sd.url]?.let {
            return it
        }
        check(inProgress.add(sd.url)) { "StructureDefinition ${sd.url} derives from itself" }
        val name = className(sd)
        val base =
            requireNotNull(resolveBase(sd)) {
                "Could not resolve base definition ${sd.baseDefinition} of ${sd.url}"
            }
        use(base)
        val settings = profileSettings(sd)
        val classInfo =
            ClassInfo().also {
                it.namespace = modelName
                it.name = name
                it.identifier = sd.url
                it.label =
                    settings?.label ?: sd.modelInfoExtensions["label"]?.asString() ?: sd.title
                it.target = sd.type
                it.retrievable =
                    settings?.isRetrievable
                        ?: sd.modelInfoExtensions["isRetrievable"]?.asBoolean()
                        ?: (sd.kind == "resource" && !sd.isAbstract)
                it.baseType = base.qualifiedName
            }
        require(classes.put(name, classInfo) == null) {
            "Two classes are named $modelName.$name; the second is ${sd.url}"
        }
        classesByUrl[sd.url] = classInfo
        val root = sd.elements.firstOrNull()?.path ?: sd.type
        classInfo.element =
            buildElements(ClassContext(sd, root, name, base.qualifiedName)).toMutableList()
        classInfo.primaryCodePath = primaryCodePath(sd, classInfo, base)
        inProgress.remove(sd.url)
        return classInfo
    }

    /**
     * The path a retrieve filters by code: from the settings or the `cqf-modelInfo-primaryCodePath`
     * extension, else the base class's (the translator does not inherit it). A configured path
     * whose first step names no element of the class is reported in [warnings] and not used.
     */
    @Suppress("ReturnCount")
    private fun primaryCodePath(
        sd: StructureDefinition,
        classInfo: ClassInfo,
        base: ResolvedClass,
    ): String? {
        val inherited = local.inheritedPrimaryCodePath(base.qualifiedName)
        val configured =
            profileSettings(sd)?.primaryCodePath
                ?: sd.modelInfoExtensions["primaryCodePath"]?.asString()
                ?: return inherited
        val element = configured.substringBefore('.')
        if (
            classInfo.element.none { it.name == element } &&
                local.inheritedElement(base.qualifiedName, element) == null
        ) {
            warnings +=
                "Ignored primaryCodePath '$configured' for ${sd.url}: ${classInfo.name} has no " +
                    "element '$element'" +
                    (inherited?.let { "; using '$it' from ${base.qualifiedName}" } ?: "")
            return inherited
        }
        return configured
    }

    /**
     * The class [sd] derives from. A base with no class of its own, such as FHIR's `vitalsigns`
     * profile, is walked past through [dependencies] to the nearest one that has a class, and
     * failing that to the class for the resource or type [sd] constrains.
     */
    private fun resolveBase(sd: StructureDefinition): ResolvedClass? {
        var url = sd.baseDefinition
        val seen = HashSet<String>()
        while (url != null && seen.add(url)) {
            local.resolveCanonical(url)?.let {
                return it
            }
            url = dependencies[url.substringBefore('|')]?.baseDefinition
        }
        return if (sd.derivation == "constraint") {
            local.resolveCanonical("$FHIR_STRUCTURE_DEFINITION${sd.type}")
        } else null
    }

    /** The class whose elements are being built: a profile, or one of its backbone elements. */
    private class ClassContext(
        val sd: StructureDefinition,
        val path: String,
        val className: String,
        val baseClass: String,
    )

    private fun buildElements(owner: ClassContext): List<ClassInfoElement> =
        owner.sd.elements
            .filter { !it.isInSlice && parentPath(it.path) == owner.path && isOwnElement(it) }
            .mapNotNull { buildElement(owner, it) }

    @Suppress("ReturnCount")
    private fun buildElement(owner: ClassContext, ed: ElementDefinition): ClassInfoElement? {
        val name = ed.path.substringAfterLast('.').removeSuffix("[x]")
        val inherited = local.inheritedElement(owner.baseClass, name)
        val itemType = elementType(owner, ed, name, inherited?.type?.unwrapList()) ?: return null
        val type = if (isList(ed)) ElementType.ListOf(itemType) else itemType
        val prohibited = ed.max == "0"
        val unchanged = inherited?.type == type && !prohibited
        if (settings.emitChangedOnly && unchanged) return null
        return ClassInfoElement().also {
            it.name = name
            type.applyTo(it)
            if (prohibited) it.prohibited = true
        }
    }

    @Suppress("ReturnCount")
    private fun elementType(
        owner: ClassContext,
        ed: ElementDefinition,
        name: String,
        inherited: ElementType?,
    ): ElementType? {
        ed.contentReference?.let {
            return ElementType.Named(
                "$modelName.${backboneClassName(owner.sd, it.substringAfter('#'))}"
            )
        }
        if (ed.types.size == 1 && ed.types[0].code in BACKBONE_CODES && hasChildren(owner.sd, ed)) {
            return backboneElementType(owner, ed, name, inherited)
        }
        val types = ed.types.map { typeOf(it) }
        return when {
            types.isEmpty() -> inherited
            types.size > 1 -> ElementType.Choice(types)
            inherited is ElementType.Named && keepsInheritedType(types[0], inherited) -> inherited
            else -> types[0]
        }
    }

    /**
     * A profile cannot widen an element, so a narrower inherited type is kept:
     * - a required binding gives an inherited `code` element an enum type, e.g.
     *   `FHIR.AdministrativeGender`;
     * - a snapshot may drop a type profile the base declares, e.g. `Quantity` for
     *   `FHIR.SimpleQuantity`.
     */
    @Suppress("ReturnCount")
    private fun keepsInheritedType(type: ElementType, inherited: ElementType.Named): Boolean {
        if (type !is ElementType.Named || type == inherited) return false
        if (type == ElementType.Named(fhirType("code"))) return true
        return local.classChain(inherited.qualifiedName).any {
            it.qualifiedName == type.qualifiedName
        }
    }

    private fun backboneElementType(
        owner: ClassContext,
        ed: ElementDefinition,
        name: String,
        inherited: ElementType?,
    ): ElementType {
        val backboneName = "${owner.className}.${name.replaceFirstChar { it.uppercaseChar() }}"
        val baseType =
            (inherited as? ElementType.Named)?.qualifiedName ?: fhirType(ed.types[0].code)
        val classInfo =
            ClassInfo().also {
                it.namespace = modelName
                it.name = backboneName
                it.retrievable = false
                it.baseType = baseType
            }
        local.resolveClass(baseType)?.let { use(it) }
        // Registered before its elements are built, so a contentReference inside can find it
        classes[backboneName] = classInfo
        classInfo.element =
            buildElements(ClassContext(owner.sd, ed.path, backboneName, baseType)).toMutableList()
        if (settings.emitChangedOnly && classInfo.element.isEmpty() && inherited != null) {
            classes.remove(backboneName)
            droppedBackbones["$modelName.$backboneName"] = inherited
            return inherited
        }
        return ElementType.Named("$modelName.$backboneName")
    }

    /**
     * A `contentReference` names the backbone class for its path before `emitChangedOnly` may drop
     * that class; such references take the dropped class's inherited type instead.
     */
    private fun replaceDroppedBackbones() {
        if (droppedBackbones.isEmpty()) return
        for (classInfo in classes.values) {
            for (element in classInfo.element) {
                val type = ElementType.of(element, modelName) ?: continue
                val replaced = type.replace(droppedBackbones)
                if (replaced != type) {
                    element.elementType = null
                    element.elementTypeSpecifier = null
                    replaced.applyTo(element)
                }
            }
        }
    }

    /** The class for the backbone element at [path], e.g. `Observation.component`. */
    private fun backboneClassName(sd: StructureDefinition, path: String): String {
        val segments = path.split('.')
        val root = className(sd)
        return segments.drop(1).fold(root) { acc, segment ->
            "$acc.${segment.replaceFirstChar { it.uppercaseChar() }}"
        }
    }

    @Suppress("ReturnCount")
    private fun typeOf(type: TypeRef): ElementType {
        for (profile in type.profiles) {
            val resolved = local.resolveCanonical(profile) ?: continue
            use(resolved)
            return ElementType.Named(resolved.qualifiedName)
        }
        if (type.code.startsWith(SYSTEM_TYPE_PREFIX)) {
            return ElementType.Named("System.${type.code.removePrefix(SYSTEM_TYPE_PREFIX)}")
        }
        return ElementType.Named(fhirType(type.code))
    }

    /** The class the model this IG builds on uses for a FHIR type, e.g. `FHIR.boolean`. */
    private fun fhirType(code: String): String {
        val resolved = resolver.resolveCanonical("$FHIR_STRUCTURE_DEFINITION$code")
        if (resolved != null) {
            use(resolved)
            return resolved.qualifiedName
        }
        return "FHIR.$code"
    }

    private fun use(resolved: ResolvedClass) {
        val name = resolved.model.name ?: return
        if (name != modelName && name != "System") {
            requiredModels.getOrPut(name) { resolved.modelSpecifier }
        }
    }

    private fun buildContexts(): List<ContextInfo> =
        local.contexts().mapNotNull { context ->
            val candidates =
                definitions.values.filter {
                    it.type == context.name &&
                        isIncluded(it) &&
                        classesByUrl[it.url]?.retrievable == true
                }
            // The profile the others build on; none when two unrelated profiles both qualify
            val sd =
                candidates.singleOrNull { isRootProfile(it, candidates) } ?: return@mapNotNull null
            ContextInfo().also {
                it.name = context.name
                it.keyElement = context.keyElement
                it.contextType =
                    NamedTypeSpecifier().also { type ->
                        type.namespace = modelName
                        type.name = classesByUrl.getValue(sd.url).name
                    }
            }
        }

    /** True if every other candidate derives, directly or not, from [sd]. */
    private fun isRootProfile(sd: StructureDefinition, candidates: List<StructureDefinition>) =
        candidates.all { c ->
            generateSequence(c) { definitions[it.baseDefinition] }.any { it.url == sd.url }
        }

    private fun hasChildren(sd: StructureDefinition, ed: ElementDefinition): Boolean =
        sd.elements.any { !it.isInSlice && parentPath(it.path) == ed.path && isOwnElement(it) }

    /** Elements every Resource or Element has (id, meta, extension, ...) are not restated. */
    private fun isOwnElement(ed: ElementDefinition): Boolean =
        ed.basePath?.substringBefore('.') !in INHERITED_ROOTS

    /**
     * Whether the element is list-valued, taken from the cardinality of the element it profiles
     * (`base.max`), not from the profile's own `max`.
     *
     * A profile can cap a list-valued element at 1 (US Core's `CareTeam.participant.role`,
     * `Coverage.payor` and `Device.udiCarrier`, for example), and the translator would accept a
     * singular element there: [org.hl7.cql.model.ClassType] allows a redeclared `List<T>` to narrow
     * to `T`. But a profile only constrains a resource; it doesn't change its structure. The data a
     * retrieve returns is still an instance of the base resource, whose property is a list, so an
     * expression typed against a singular element fails at run time when the data access layer
     * hands it a list. Until the data access layer can unwrap a list capped at 1, a profiled
     * element keeps the list-ness of the element it profiles. cqf-tooling used the profile's `max`,
     * so published models declare some of these elements singular.
     */
    private fun isList(ed: ElementDefinition): Boolean = (ed.baseMax ?: ed.max) !in SINGLE

    private fun parentPath(path: String): String = path.substringBeforeLast('.', "")

    private fun ElementType.unwrapList(): ElementType =
        if (this is ElementType.ListOf) elementType else this

    companion object {
        private const val FHIR_URL = "http://hl7.org/fhir"
        private const val FHIR_STRUCTURE_DEFINITION = "http://hl7.org/fhir/StructureDefinition/"
        private const val FHIR_RESOURCE = "${FHIR_STRUCTURE_DEFINITION}Resource"
        private const val SYSTEM_TYPE_PREFIX = "http://hl7.org/fhirpath/System."
        private const val SYSTEM_VERSION = "1.0.0"
        private const val PATIENT = "Patient"
        private const val DEFAULT_BIRTH_DATE_PROPERTY = "birthDate"
        private val BACKBONE_CODES = setOf("BackboneElement", "Element")
        private val INHERITED_ROOTS =
            setOf("Resource", "DomainResource", "Element", "BackboneElement")
        private val SINGLE = setOf("0", "1")
    }
}
