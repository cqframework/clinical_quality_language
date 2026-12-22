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
 * Builds a Derived ModelInfo from a package's StructureDefinitions, following the Using CQL with
 * FHIR IG's rules:
 * - one class per profile, resource and data type the package defines (extensions get none: they
 *   are reached through the model's Common library);
 * - each class derives from the class of its `baseDefinition`, in this model or one it requires, or
 *   from `System.Any` if it has none (`Element` and `Resource`);
 * - a profile restates the elements of the type it constrains, keeping the types of the model it
 *   builds on (FHIR), so FHIRHelpers conversions apply;
 * - a type definition (a specialization) has the elements it defines, not those it inherits. A
 *   primitive's `value` has the CQL type of the primitive it specializes, so `positiveInt.value` is
 *   a `System.Integer`, as `integer.value` is, and a `code` element with a required binding gets an
 *   enum class named for the binding;
 * - each backbone element gets a class named for its profile or type and path, e.g.
 *   `BloodPressureProfile.Component`.
 *
 * Given FHIR core, it builds the FHIR model: every resource and data type, FHIR's own profiles such
 * as `vitalsigns`, the FHIRHelpers conversions, and a context for each compartment.
 *
 * Models the IG builds on are reached through [resolver]; each one that supplies a type becomes a
 * `requiredModelInfo` entry.
 */
@Suppress("TooManyFunctions", "LongParameterList", "LargeClass")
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
    /** The package's SearchParameters. With `includeMetadata`, each gives its classes a search. */
    private val searchParameters: List<SearchParameterDefinition> = emptyList(),
    /**
     * The package's CompartmentDefinitions. A model that defines resources takes its contexts from
     * them, and each resource's relationships to those contexts.
     */
    compartments: List<CompartmentDefinition> = emptyList(),
    /**
     * The `name` of the ValueSet with this canonical url (without a version), if it is known. An
     * enum class whose binding name another class has takes it (see [enumType]).
     */
    private val valueSetNames: (String) -> String? = { null },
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
    private val contextCompartments = contextCompartments(compartments)
    /** The enum classes, in the order they were built. */
    private val enumClasses = LinkedHashSet<String>()

    /**
     * The enum class for each binding, by the class name its binding name gives and the value set
     * it binds: two bindings share a class only when both match.
     */
    private val enumClassesByBinding = HashMap<Pair<String, String?>, String>()

    /** The value set each enum class is for, if its binding names one. */
    private val enumValueSets = HashMap<String, String?>()

    /** The names of the classes for the types this model defines, such as `Patient` or `string`. */
    private val definedTypes = HashSet<String>()
    private val classes = LinkedHashMap<String, ClassInfo>()
    private val classesByUrl = HashMap<String, ClassInfo>()
    private val inProgress = HashSet<String>()

    /**
     * Classes whose elements are still to be built. A class is registered as soon as its base is
     * known and its elements are built afterwards, in the order classes were registered (so a base
     * class's before those of the classes derived from it): an element can then name a class whose
     * own elements lead back to it, as `Extension.value[x]` names `string`, which is an `Element`
     * with `extension`s.
     */
    private val pendingElements = ArrayDeque<() -> Unit>()
    private val requiredModels = LinkedHashMap<String, ResolvedClass>()

    /** Backbone classes `emitChangedOnly` dropped, with the inherited type that stands in. */
    private val droppedBackbones = HashMap<String, ElementType>()

    /** Backbone classes that stand in for an inherited one, with its type. */
    private val restatedBackbones = HashMap<String, ElementType>()

    /** Problems the builder worked around, such as a setting that names no element. */
    val warnings: MutableList<String> = ArrayList()

    /** Classes whose configured primaryCodePath was ignored, which already have a warning. */
    private val ignoredPrimaryCodePaths = HashSet<String>()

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
        while (pendingElements.isNotEmpty()) pendingElements.removeFirst()()
        pruneUnchanged()
        checkLabels()
        model.typeInfo = classes.values.sortedBy { it.name }.toMutableList()
        // A model that maps to nothing else has no target: the translator would rewrite each
        // `using` of it to the target, without a version. The Using CQL IG's settings give the base
        // FHIR model its own url as its target.
        model.targetUrl =
            (settings.targetUrl ?: resolver.resolveCanonical(FHIR_RESOURCE)?.model?.url ?: FHIR_URL)
                .takeIf { it != model.url }
        model.targetQualifier = settings.targetQualifier ?: modelName.lowercase()
        model.conversionInfo = conversions(modelName, definedTypes, enumClasses).toMutableList()
        buildContextParts()
        model.requiredModelInfo =
            (listOf(ModelSpecifier().withName("System").withVersion(SYSTEM_VERSION)) +
                    orderedRequiredModels())
                .toMutableList()
        return model
    }

    /**
     * The contexts: one per compartment when the model defines the compartments' resources, else
     * the classes for the contexts of the models it builds on. The patient class and its birth date
     * come from the settings, else from the Patient context; a birth date whose type is one of this
     * model's primitives is read through its value (`birthDate.value`).
     */
    private fun buildContextParts() {
        val fromCompartments = compartmentContexts(modelName, contextCompartments, definedTypes)
        model.contextInfo = fromCompartments.ifEmpty { buildContexts() }.toMutableList()
        model.patientClassName =
            settings.patientClassName
                ?: model.contextInfo.firstOrNull { it.name == PATIENT }?.contextType?.name
        val patient = model.patientClassName?.substringAfterLast('.') ?: return
        val birthDate = settings.patientBirthDatePropertyName ?: defaultBirthDate(patient)
        model.patientBirthDatePropertyName = birthDate
        model.contextInfo.firstOrNull { it.name == PATIENT }?.birthDateElement = birthDate
    }

    private fun defaultBirthDate(patientClass: String): String {
        val type =
            classes[patientClass]
                ?.element
                ?.firstOrNull { it.name == DEFAULT_BIRTH_DATE_PROPERTY }
                ?.elementType
        val primitive = type?.let { classes[it.removePrefix("$modelName.")] }
        return if (primitive?.element?.any { it.name == VALUE } == true) {
            "$DEFAULT_BIRTH_DATE_PROPERTY.$VALUE"
        } else DEFAULT_BIRTH_DATE_PROPERTY
    }

    /**
     * The label without a configured one. A profile of a type another model defines is labelled
     * with its title, as published IG models are. A class in the model that defines its type is
     * labelled with its name, as the published FHIR models are: the translator resolves labels
     * across every model a library uses, and FHIR's vitalsigns profile has the title "Vital Signs
     * Profile", which US Core's settings give its own vital signs profile.
     */
    private fun defaultLabel(sd: StructureDefinition): String =
        (if (sd.type in localTypes) null else sd.title) ?: className(sd)

    /** The types this package defines, such as `Patient` in FHIR core. */
    private val localTypes: Set<String> by lazy {
        definitions.values.filter { it.isSpecialization }.map { it.type }.toSet()
    }

    /**
     * The translator resolves a type name through labels too, so a label that names another class,
     * or that another class also has, would send a retrieve to the wrong class. The Using CQL IG's
     * settings for FHIR 4.0.1 label CommunicationRequest `AllergyIntolerance`, for one, and five of
     * R4's lipid profiles are all titled "Example Lipid Profile". Every label is checked, a default
     * one too, against the names and labels of this model's other classes and of the classes of the
     * models it requires (an IG profile titled `Patient` would make `[Patient]` ambiguous with
     * `FHIR.Patient`). A label that clashes is reported in [warnings] and replaced with the
     * default, if that doesn't clash, else with the class's name.
     */
    private fun checkLabels() {
        val ownNames =
            classes.values
                .flatMap { c -> listOfNotNull(c.name, c.label).distinct().map { it to c } }
                .groupBy({ it.first }, { it.second })
        val requiredNames =
            requiredModels.values
                .map { it.model }
                .distinctBy { it.name }
                .flatMap { model ->
                    model.typeInfo.filterIsInstance<ClassInfo>().flatMap { c ->
                        listOfNotNull(c.name, c.label).distinct().map {
                            it to "${model.name}.${c.name}"
                        }
                    }
                }
                .toMap()
        // A label that is the class's own name is left to the name: another class that takes
        // it as its label is the one that clashes
        fun clash(classInfo: ClassInfo, label: String): String? =
            if (label == classInfo.name) null
            else
                ownNames[label]?.firstOrNull { it !== classInfo }?.let { "$modelName.${it.name}" }
                    ?: requiredNames[label]
        for ((sdUrl, classInfo) in classesByUrl) {
            val label = classInfo.label
            val clashes = label?.let { clash(classInfo, it) } ?: continue
            val default = defaultLabel(definitions.getValue(sdUrl))
            val replacement =
                default?.takeIf { it != label && clash(classInfo, it) == null } ?: classInfo.name
            warnings +=
                "Ignored label '$label' for $sdUrl: $clashes has that name or label; using " +
                    "'$replacement'"
            classInfo.label = replacement
        }
    }

    /**
     * The models this one requires, each after the models it requires in turn, and otherwise by
     * name, so the order doesn't depend on the order the StructureDefinitions were read in.
     */
    private fun orderedRequiredModels(): List<ModelSpecifier> {
        val ordered = LinkedHashMap<String, ModelSpecifier>()
        val visiting = HashSet<String>()
        fun visit(name: String) {
            val required = requiredModels[name] ?: return
            if (name in ordered || !visiting.add(name)) return
            required.model.requiredModelInfo.mapNotNull { it.name }.sorted().forEach(::visit)
            ordered[name] = required.modelSpecifier
        }
        requiredModels.keys.sorted().forEach(::visit)
        return ordered.values.toList()
    }

    private fun profileSettings(sd: StructureDefinition): ProfileSettings? =
        settings.profiles[sd.url]

    private fun isIncluded(sd: StructureDefinition): Boolean {
        val explicit =
            profileSettings(sd)?.isIncluded ?: sd.modelInfoExtensions["isIncluded"]?.asBoolean()
        if (explicit == false) return false
        return sd.kind != "logical" && !sd.isExtension
    }

    /**
     * Each class's name: the StructureDefinition's name as an identifier (`observation-bp` gives
     * `ObservationBp`), without the model-name prefix. Where two names give the same class name, as
     * five of R4's lipid profiles, all called "Example Lipid Profile", do, each takes its id
     * instead. An id that gives a name already taken has a number added, with a warning.
     */
    private val classNames: Map<String, String> by lazy {
        val included = definitions.values.filter { isIncluded(it) }.sortedBy { it.url }
        val byName = included.groupBy { identifier(it.name) }
        val names = HashMap<String, String>()
        val taken = HashSet<String>()
        for ((name, sds) in byName) {
            if (sds.size == 1) {
                names[sds.single().url] = name
                taken += name
            }
        }
        for (sds in byName.values.filter { it.size > 1 }) {
            for (sd in sds) {
                val byId = identifier(sd.id ?: sd.url.substringAfterLast('/'))
                val name = unusedName(byId, taken)
                if (name != byId) {
                    warnings +=
                        "${sd.url} is named $modelName.$name: its name and its id give names " +
                            "other classes have"
                }
                names[sd.url] = name
                taken += name
            }
        }
        names
    }

    /** [preferred], or else [preferred] with the first number that gives a name not [taken]. */
    private fun unusedName(preferred: String, taken: Set<String>): String =
        generateSequence(1) { it + 1 }
            .map { if (it == 1) preferred else "$preferred$it" }
            .first { it !in taken }

    private fun identifier(name: String): String {
        val identifier = classNameOf(name)
        val stripped = identifier.removePrefix(modelName)
        return if (stripped.isNotEmpty() && stripped.first().isLetter()) stripped else identifier
    }

    private fun className(sd: StructureDefinition): String =
        classNames[sd.url] ?: identifier(sd.name)

    private fun buildClass(sd: StructureDefinition): ClassInfo {
        classesByUrl[sd.url]?.let {
            return it
        }
        check(inProgress.add(sd.url)) { "StructureDefinition ${sd.url} derives from itself" }
        val name = className(sd)
        // Element and Resource have no base definition; they derive from System.Any
        val base =
            if (sd.baseDefinition == null) null
            else
                requireNotNull(resolveBase(sd)) {
                    "Could not resolve base definition ${sd.baseDefinition} of ${sd.url}"
                }
        base?.let { use(it) }
        val baseType = base?.qualifiedName ?: SYSTEM_ANY
        val profile = profileSettings(sd)
        val classInfo =
            ClassInfo().also {
                it.namespace = modelName
                it.name = name
                it.identifier = sd.url
                it.label =
                    profile?.label
                        ?: sd.modelInfoExtensions["label"]?.asString()
                        ?: defaultLabel(sd)
                // A type is its own target
                if (!sd.isSpecialization) it.target = sd.type
                // A resource is retrievable unless it is abstract, but for Resource itself, the
                // root of the resources: [Resource] retrieves every resource
                it.retrievable =
                    profile?.isRetrievable
                        ?: sd.modelInfoExtensions["isRetrievable"]?.asBoolean()
                        ?: (sd.kind == "resource" && (!sd.isAbstract || isRootResource(sd)))
                it.baseType = baseType
            }
        require(classes.put(name, classInfo) == null) {
            "Two classes are named $modelName.$name; the second is ${sd.url}"
        }
        if (sd.isSpecialization) definedTypes += name
        classesByUrl[sd.url] = classInfo
        inProgress.remove(sd.url)
        pendingElements.addLast { buildMembers(sd, classInfo, base) }
        return classInfo
    }

    /** True for Resource, whose base (none in R4, `Base` in R5) is not a resource. */
    private fun isRootResource(sd: StructureDefinition): Boolean =
        sd.isSpecialization &&
            (sd.baseDefinition?.let { definitions[it] ?: dependencies[it] }?.kind != "resource")

    private fun buildMembers(sd: StructureDefinition, classInfo: ClassInfo, base: ResolvedClass?) {
        val root = sd.elements.firstOrNull()?.path ?: sd.type
        classInfo.element =
            buildElements(ClassContext(sd, root, classInfo.name!!, classInfo.baseType!!))
                .toMutableList()
        classInfo.primaryCodePath = primaryCodePath(sd, classInfo, base)
        if (sd.kind == "resource" && sd.isSpecialization) {
            if (settings.includeMetadata) {
                classInfo.search = searchInfos(sd.type, searchParameters, modelName).toMutableList()
            }
            // The resource's relationships to each context, from the compartments
            classInfo.contextRelationship =
                contextRelationships(sd.type, contextCompartments, searchParameters).toMutableList()
        }
        val lacksCodePath = classInfo.retrievable == true && classInfo.primaryCodePath == null
        // A profile whose configured path was ignored already has a warning
        if (!sd.isSpecialization && lacksCodePath && classInfo.name !in ignoredPrimaryCodePaths) {
            DEFAULT_CODE_PATHS.firstOrNull { elementType(classInfo, base, it) != null }
                ?.let {
                    warnings +=
                        "${classInfo.name} is retrievable but has no primaryCodePath, so a " +
                            "retrieve of it can't filter by code, though it has an element '$it'"
                }
        }
    }

    /**
     * The path a retrieve filters by code: from the settings or the `cqf-modelInfo-primaryCodePath`
     * extension, else the base class's (the translator does not inherit it), else, for a resource,
     * the first of `code`, `type` and `category` that is coded (see [defaultCodePath]).
     *
     * A configured path whose first step names no element of the class is reported in [warnings]
     * and not used. A configured path to a CodeableReference, as R4's
     * `MedicationRequest.medication` is in R5, reads through its `concept`.
     */
    private fun primaryCodePath(
        sd: StructureDefinition,
        classInfo: ClassInfo,
        base: ResolvedClass?,
    ): String? {
        val inherited = base?.let { local.inheritedPrimaryCodePath(it.qualifiedName) }
        val fallback = inherited ?: defaultCodePath(sd, classInfo, base)
        val configured =
            profileSettings(sd)?.primaryCodePath
                ?: sd.modelInfoExtensions["primaryCodePath"]?.asString()
        val element = configured?.substringBefore('.')
        val type = element?.let { elementType(classInfo, base, it) }
        if (configured != null && type == null) {
            ignoredPrimaryCodePaths += classInfo.name!!
            val using =
                when (fallback) {
                    null -> ""
                    inherited -> "; using '$fallback' from ${base?.qualifiedName}"
                    else -> "; using '$fallback'"
                }
            warnings +=
                "Ignored primaryCodePath '$configured' for ${sd.url}: ${classInfo.name} has no " +
                    "element '$element'$using"
        }
        return when {
            type == null -> fallback
            configured == element && type.itemType() == named("CodeableReference") ->
                "$configured.concept"
            else -> configured
        }
    }

    /** The type of [classInfo]'s element called [name], its own or inherited. */
    private fun elementType(
        classInfo: ClassInfo,
        base: ResolvedClass?,
        name: String,
    ): ElementType? =
        classInfo.element.firstOrNull { it.name == name }?.let { ElementType.of(it, modelName) }
            ?: base?.let { local.inheritedElement(it.qualifiedName, name)?.type }

    /**
     * For a retrievable resource with no configured path, the first of `code`, `type` and
     * `category` that is a CodeableConcept, Coding or code (or a list of them), its own or
     * inherited. Settings for the resource override it.
     */
    private fun defaultCodePath(
        sd: StructureDefinition,
        classInfo: ClassInfo,
        base: ResolvedClass?,
    ): String? {
        if (sd.kind != "resource" || classInfo.retrievable != true) return null
        val coded = CODED_TYPES.map { named(it) }.toSet()
        return DEFAULT_CODE_PATHS.firstOrNull {
            elementType(classInfo, base, it)?.itemType() in coded
        }
    }

    private fun named(fhirType: String): ElementType = ElementType.Named(fhirType(fhirType))

    /**
     * The class [sd] derives from. A base with no class of its own, such as FHIR's `vitalsigns`
     * profile or one of this IG's profiles that is excluded, is walked past to the nearest one that
     * has a class, and failing that to the class for the resource or type [sd] constrains.
     */
    private fun resolveBase(sd: StructureDefinition): ResolvedClass? {
        var url = sd.baseDefinition
        val seen = HashSet<String>()
        while (url != null && seen.add(url)) {
            local.resolveCanonical(url)?.let {
                return it
            }
            val key = url.substringBefore('|')
            url = (definitions[key] ?: dependencies[key])?.baseDefinition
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
            .filter {
                !it.isInSlice && parentPath(it.path) == owner.path && isOwnElement(owner.sd, it)
            }
            .mapNotNull { buildElement(owner, it) }

    @Suppress("ReturnCount")
    private fun buildElement(owner: ClassContext, ed: ElementDefinition): ClassInfoElement? {
        val name = ed.path.substringAfterLast('.').removeSuffix("[x]")
        val inherited = local.inheritedElement(owner.baseClass, name)
        val itemType = elementType(owner, ed, name, inherited?.type?.unwrapList()) ?: return null
        val list = isList(ed)
        // A redeclaration can't widen T to List<T>, so an element the class it inherits from
        // declares singular stays singular (see isList)
        val keptSingular = list && inherited != null && inherited.type !is ElementType.ListOf
        val type = if (list && !keptSingular) ElementType.ListOf(itemType) else itemType
        checkRedeclaration(owner, name, type, inherited)
        val prohibited = ed.max == "0"
        val unchanged = inherited?.type == type && !prohibited
        if (settings.emitChangedOnly && unchanged) return null
        // Reported once, for the model that declares it singular, not for each class of this
        // model that inherits it
        if (keptSingular && inherited!!.owner.model.name != modelName) {
            warnings +=
                "${owner.className}.$name is singular, as ${inherited.owner.qualifiedName} " +
                    "declares it, though its data is a list"
        }
        return ClassInfoElement().also {
            it.name = name
            type.applyTo(it)
            if (prohibited) it.prohibited = true
            if (settings.includeMetadata) it.applyMetadata(ed, owner.sd.url)
        }
    }

    /**
     * Fails if [type] can't redeclare the element it inherits: the translator would refuse to load
     * the model. The rule is the translator's (see `ClassType`): the type must be a subtype of the
     * inherited one, or of its item type if that is a list, or, for a choice, compatible with it.
     * This happens when a profile's base is in a model whose types are not FHIR's, such as a
     * flattened model, where `Patient.active` is a `System.Boolean` rather than a `FHIR.boolean`.
     */
    private fun checkRedeclaration(
        owner: ClassContext,
        name: String,
        type: ElementType,
        inherited: InheritedElement?,
    ) {
        val base = inherited?.type ?: return
        val redeclarable =
            isSubType(type, base) ||
                (base is ElementType.ListOf && isSubType(type, base.elementType)) ||
                (base is ElementType.Choice && isCompatible(type, base))
        check(redeclarable) {
            "$modelName.${owner.className}.$name is $type, which can't redeclare the $base that " +
                "${inherited.owner.qualifiedName} declares: ${owner.sd.url} can't be built on " +
                "${inherited.owner.model.name} ${inherited.owner.model.version}"
        }
    }

    /**
     * True if [type] is [of] or a subtype of it. A class whose ancestry can't be followed to its
     * end, through a model the builder can't see, is taken to be one: the translator checks it.
     */
    private fun isSubType(type: ElementType, of: ElementType): Boolean =
        when {
            type == of || of == ElementType.Named(SYSTEM_ANY) -> true
            type is ElementType.ListOf ->
                of is ElementType.ListOf && isSubType(type.elementType, of.elementType)
            type is ElementType.Choice ->
                if (of is ElementType.Choice) {
                    type.choices.all { t -> of.choices.any { isSubType(t, it) } }
                } else type.choices.all { isSubType(it, of) }
            type is ElementType.Named && of is ElementType.Named ->
                isSubClass(type.qualifiedName, of.qualifiedName)
            else -> false
        }

    @Suppress("ReturnCount")
    private fun isSubClass(name: String, of: String): Boolean {
        // A System type derives only from System.Any
        if (name.startsWith(SYSTEM_PREFIX)) return false
        var last: ResolvedClass? = null
        for (current in local.classChain(name)) {
            if (current.qualifiedName == of) return true
            last = current
        }
        // Not a class any model the builder sees has
        if (last == null) return true
        val end = last.classInfo.baseType ?: return false
        return end != SYSTEM_ANY &&
            local.resolveClass(end) == null &&
            local.resolveClass("${last.model.name}.$end") == null
    }

    /** The translator's `ChoiceType.isCompatibleWith`, for a type redeclaring a choice. */
    private fun isCompatible(type: ElementType, choice: ElementType.Choice): Boolean =
        if (type is ElementType.Choice) {
            isSubType(type, choice) || isSubType(choice, type)
        } else choice.choices.any { isSubType(type, it) || isSubType(it, type) }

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
        if (owner.sd.isSpecialization) {
            if (isPrimitiveValue(owner.sd, ed)) return primitiveValueType(owner.sd)
            enumType(ed)?.let {
                return it
            }
        }
        return declaredType(
            owner,
            name,
            ed.types.flatMap { typesOf(it, ed, owner.sd) }.distinct(),
            inherited,
        )
    }

    /** The type of an element declared with [types], which redeclares [inherited] if not null. */
    private fun declaredType(
        owner: ClassContext,
        name: String,
        types: List<ElementType>,
        inherited: ElementType?,
    ): ElementType? =
        when {
            types.isEmpty() -> inherited
            types.size > 1 && (inherited == null || inherited is ElementType.Choice) ->
                ElementType.Choice(types)
            types.size > 1 -> {
                // A choice is not a subtype of a single type, so it can't redeclare one
                warnings +=
                    "${owner.className}.$name allows ${types.joinToString(", ")}, but a choice " +
                        "can't redeclare $inherited, so it keeps $inherited"
                inherited
            }
            inherited is ElementType.Named && keepsInheritedType(types[0], inherited) -> inherited
            else -> types[0]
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
        if (inherited != null) restatedBackbones["$modelName.$backboneName"] = inherited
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
     * Under `emitChangedOnly`, removes what the first pass could not tell was unchanged. A
     * `contentReference` names the backbone class for its path before that class may be dropped,
     * and backbone classes can reference each other (`QuestionnaireResponse.item` and
     * `item.answer`), so a backbone class whose elements differ from the ones it inherits only by
     * referencing such classes is dropped with them. References to dropped classes take their
     * inherited types, elements that are then unchanged are removed, and so on until nothing
     * changes.
     */
    private fun pruneUnchanged() {
        if (!settings.emitChangedOnly) return
        do {
            val dropped = unchangedBackbones()
            for ((name, inherited) in dropped) {
                classes.remove(name.removePrefix("$modelName."))
                droppedBackbones[name] = inherited
            }
            replaceDroppedBackbones()
            for (classInfo in classes.values) {
                val base = classInfo.baseType ?: continue
                classInfo.element.removeAll { element ->
                    element.prohibited != true &&
                        ElementType.of(element, modelName) ==
                            local.inheritedElement(base, element.name!!)?.type
                }
            }
        } while (dropped.isNotEmpty())
    }

    /**
     * The restated backbone classes that change nothing once each of them is read as the type it
     * stands in for: the largest set in which no class has an element that still differs from the
     * one it inherits.
     */
    private fun unchangedBackbones(): Map<String, ElementType> {
        var candidates =
            restatedBackbones.filterKeys { classes.containsKey(it.removePrefix("$modelName.")) }
        while (candidates.isNotEmpty()) {
            val replacements = resolvedReplacements(candidates)
            val changed =
                candidates.keys.filter { name ->
                    val classInfo = classes.getValue(name.removePrefix("$modelName."))
                    classInfo.element.any { element ->
                        val inherited =
                            classInfo.baseType?.let {
                                local.inheritedElement(it, element.name!!)?.type
                            }
                        element.prohibited == true ||
                            ElementType.of(element, modelName)?.replace(replacements) !=
                                inherited?.replace(replacements)
                    }
                }
            if (changed.isEmpty()) break
            candidates = candidates - changed.toSet()
        }
        return candidates
    }

    /** Each class in [dropped] mapped to the type it stands in for, through dropped classes. */
    private fun resolvedReplacements(dropped: Map<String, ElementType>): Map<String, ElementType> =
        dropped.mapValues { (_, type) ->
            generateSequence(type) { (it as? ElementType.Named)?.qualifiedName?.let(dropped::get) }
                .last()
        }

    /** References to a dropped backbone class take its inherited type instead. */
    private fun replaceDroppedBackbones() {
        if (droppedBackbones.isEmpty()) return
        // A dropped class's inherited type may itself be a dropped class
        val replacements = resolvedReplacements(droppedBackbones)
        for (classInfo in classes.values) {
            val base = classInfo.baseType?.let { replacements[it] as? ElementType.Named }
            if (base != null) classInfo.baseType = base.qualifiedName
            for (element in classInfo.element) {
                val type = ElementType.of(element, modelName) ?: continue
                val replaced = type.replace(replacements)
                if (replaced != type) {
                    element.elementType = null
                    element.elementTypeSpecifier = null
                    replaced.applyTo(element)
                }
            }
        }
    }

    /**
     * The class for the backbone element at [path], e.g. `Observation.component`. A slice
     * (`Provenance.agent:author`) has the class of the element it slices.
     */
    private fun backboneClassName(sd: StructureDefinition, path: String): String {
        val segments = path.split('.').map { it.substringBefore(':') }
        val root = className(sd)
        return segments.drop(1).fold(root) { acc, segment ->
            "$acc.${segment.replaceFirstChar { it.uppercaseChar() }}"
        }
    }

    /**
     * A `code` element of a type definition with a required binding: the enum class for the
     * binding, built on first use. Two bindings share a class when their names give the same class
     * name and they bind the same value set.
     *
     * A binding name another class has gives way, with a warning, to the first of these that is
     * free, or is already the enum class for the same value set:
     * - the bound ValueSet's `name`, which is the name HAPI gives its enum. R5 binds
     *   `SubscriptionStatus.status` to `SubscriptionStatus`, a resource, and the ValueSet is
     *   `SubscriptionStatusCodes`, the class `Subscription.status`'s binding already has; R5's
     *   `Specimen.combined` binds `PublicationStatus` but its ValueSet is `SpecimenCombined`;
     * - the binding name with the suffix `Codes`, if it names a class that is not an enum class;
     * - the binding name with a number added.
     */
    @Suppress("ReturnCount")
    private fun enumType(ed: ElementDefinition): ElementType? {
        val binding = ed.binding ?: return null
        if (ed.types.map { it.code } != listOf("code") || binding.strength != "required")
            return null
        val preferred =
            enumClassName(binding.name ?: return null)
                // A binding name with no letters or digits gives no class
                .ifEmpty {
                    return null
                }
        val valueSet = binding.valueSet?.substringBefore('|')
        val name =
            enumClassesByBinding.getOrPut(preferred to valueSet) {
                enumClassFor(binding.name, preferred, valueSet)
            }
        return ElementType.Named("$modelName.$name")
    }

    /** The enum class for a binding no earlier binding shares a class with (see [enumType]). */
    private fun enumClassFor(bindingName: String, preferred: String, valueSet: String?): String {
        val name = freeEnumClassName(preferred, valueSet)
        if (name != preferred) {
            val other =
                if (preferred in enumClasses) "the enum class for another binding"
                else "another class"
            warnings +=
                "The enum class for binding $bindingName (${valueSet ?: "no value set"}) " +
                    "is $modelName.$name: $modelName.$preferred is $other"
        }
        if (name !in enumClasses) {
            classes[name] = enumClass(modelName, name, fhirType("Element"))
            enumClasses += name
            enumValueSets[name] = valueSet
        }
        return name
    }

    /** The name for [enumClassFor]'s class: [preferred], or the first that stands in for it. */
    private fun freeEnumClassName(preferred: String, valueSet: String?): String {
        val taken = classes.keys + classNames.values
        if (preferred !in taken) return preferred
        // Free, or already the enum class for the same value set
        fun isFree(name: String) =
            name !in taken ||
                (valueSet != null && name in enumClasses && enumValueSets[name] == valueSet)
        val fromValueSet =
            valueSet?.let(valueSetNames)?.let { enumClassName(it) }?.takeIf { it.isNotEmpty() }
        val suffixed = "${preferred}Codes"
        return when {
            fromValueSet != null && isFree(fromValueSet) -> fromValueSet
            preferred !in enumClasses && suffixed !in taken -> suffixed
            else -> unusedName(preferred, taken)
        }
    }

    private fun isPrimitiveValue(sd: StructureDefinition, ed: ElementDefinition): Boolean =
        sd.kind == "primitive-type" && ed.path == "${sd.type}.$VALUE"

    /**
     * The CQL type of a primitive's value: that of the primitive it specializes, all the way down.
     * A snapshot can say otherwise (R4 gives `positiveInt.value` a `System.String` with a regex),
     * but the published models give every integer a `System.Integer`. R5's snapshot types
     * `integer64.value` as a `System.Integer` too, though FHIRPath and CQL both have `Long` for a
     * 64-bit integer.
     */
    private fun primitiveValueType(sd: StructureDefinition): ElementType {
        val root =
            generateSequence(sd) { primitive ->
                    primitive.baseDefinition
                        ?.let { definitions[it] }
                        ?.takeIf { it.kind == "primitive-type" }
                }
                .last()
        LONG_PRIMITIVES[root.type]?.let {
            return ElementType.Named(it)
        }
        val value = root.elements.first { it.path == "${root.type}.$VALUE" }
        return ElementType.Named(
            "System.${value.types.single().code.removePrefix(SYSTEM_TYPE_PREFIX)}"
        )
    }

    /**
     * The classes a type can be: each of its profiles that has a class, else the class for its
     * code. Several make a choice, so an expression can reach each of them, where the element it
     * inherits is a choice too (see [elementType]).
     */
    private fun typesOf(
        type: TypeRef,
        ed: ElementDefinition,
        sd: StructureDefinition,
    ): List<ElementType> {
        val profiled =
            type.profiles
                .mapNotNull { local.resolveCanonical(it) }
                .onEach { use(it) }
                .map { ElementType.Named(it.qualifiedName) }
                .distinct()
        return profiled.ifEmpty { listOf(typeOf(type, ed, sd)) }
    }

    /** The class for a type's code. */
    @Suppress("ReturnCount")
    private fun typeOf(type: TypeRef, ed: ElementDefinition, sd: StructureDefinition): ElementType {
        if (type.code.startsWith(SYSTEM_TYPE_PREFIX)) {
            // In a type definition, an element with a FHIRPath type has the FHIR type it has in
            // instances (`Resource.id` is an `id`), except an element's own id, a plain string
            if (sd.isSpecialization && type.fhirType != null && ed.basePath != ELEMENT_ID) {
                // R4's snapshot calls Resource.id a string; the specification, and R5, an id
                val fhirType = if (ed.path == RESOURCE_ID) "id" else type.fhirType
                return ElementType.Named(fhirType(fhirType))
            }
            return ElementType.Named("System.${type.code.removePrefix(SYSTEM_TYPE_PREFIX)}")
        }
        return ElementType.Named(fhirType(type.code))
    }

    /** The class the model this IG builds on uses for a FHIR type, e.g. `FHIR.boolean`. */
    private fun fhirType(code: String): String {
        val resolved = local.resolveCanonical("$FHIR_STRUCTURE_DEFINITION$code")
        if (resolved != null) {
            use(resolved)
            return resolved.qualifiedName
        }
        return "FHIR.$code"
    }

    private fun use(resolved: ResolvedClass) {
        val name = resolved.model.name ?: return
        if (name != modelName && name != "System") {
            requiredModels.getOrPut(name) { resolved }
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
            generateSequence(c) { definitions[it.baseDefinition?.substringBefore('|')] }
                .any { it.url == sd.url }
        }

    private fun hasChildren(sd: StructureDefinition, ed: ElementDefinition): Boolean =
        sd.elements.any { !it.isInSlice && parentPath(it.path) == ed.path && isOwnElement(sd, it) }

    /**
     * A profile does not restate the elements every Resource or Element has (id, meta, extension,
     * ...). A type definition has only the elements it defines (`base.path` is its own path), and a
     * primitive always has its `value`.
     */
    private fun isOwnElement(sd: StructureDefinition, ed: ElementDefinition): Boolean =
        if (sd.isSpecialization) ed.basePath == ed.path || isPrimitiveValue(sd, ed)
        else ed.basePath?.substringBefore('.') !in INHERITED_ROOTS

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
     * element keeps the list-ness of the element it profiles.
     *
     * cqf-tooling used the profile's `max`, so published models declare some of these elements
     * singular. A redeclaration can't widen `T` to `List<T>`, so [buildElement] keeps an element
     * the class it inherits from declares singular singular, with a warning: the model loads,
     * though the element fails at run time if it is reached.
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
        private const val SYSTEM_ANY = "System.Any"
        private const val SYSTEM_PREFIX = "System."
        private const val ELEMENT_ID = "Element.id"
        private const val RESOURCE_ID = "Resource.id"
        private const val VALUE = "value"
        private const val PATIENT = "Patient"
        private const val DEFAULT_BIRTH_DATE_PROPERTY = "birthDate"
        private val BACKBONE_CODES = setOf("BackboneElement", "Element")
        private val INHERITED_ROOTS =
            setOf("Resource", "DomainResource", "Element", "BackboneElement")
        private val SINGLE = setOf("0", "1")
        /**
         * Elements a retrieve would likely filter by: the default primaryCodePath is the first that
         * is coded, and a class with one but no path is warned.
         */
        private val DEFAULT_CODE_PATHS = listOf("code", "type", "category")
        private val CODED_TYPES = listOf("CodeableConcept", "Coding", "code")

        /** Primitives whose value CQL types more precisely than FHIRPath does. */
        private val LONG_PRIMITIVES = mapOf("integer64" to "System.Long")
    }
}
