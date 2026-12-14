package org.cqframework.cql.modelinfo.fhir

import org.hl7.elm_modelinfo.r1.ModelInfo

/**
 * Builds a model's Common library: CQL source with one fluent function per extension the IG
 * defines, for each element the extension may be used on. Derived models have no extension
 * elements, so these functions are how an author reaches an extension: `Patient.race()`.
 * - The library is `<model name>Common`, with the model's version. It uses only FHIR, and needs no
 *   other library.
 * - A function takes the FHIR type of each `element` context the extension declares, so every
 *   profile of that type can call it.
 * - Its name is the extension's `name` with the model name prefix and `Extension` removed, in lower
 *   camel case: `USCoreRaceExtension` becomes `race`. A `label` in the settings overrides it.
 * - A simple extension returns its value, cast to the extension's value type, or a choice of them.
 *   A complex extension returns a tuple with an element per sub-extension, each typed the same way.
 * - A function returns a single value when the IG's profiles slice the extension on the function's
 *   type and every such slice caps it at 1, and a list otherwise. A type the profiles cap it on
 *   that derives from a context type, such as ServiceRequest under a `Resource` context, gets its
 *   own function returning a single value. A sub-extension is a list unless the extension caps it
 *   at 1.
 *
 * @param model the model built from the same IG, for the library's name and version
 * @param structureDefinitions the IG's StructureDefinitions: its extensions and the profiles that
 *   use them
 * @param resolver resolves FHIR types, such as the class for an extension's context
 */
class CommonLibraryBuilder(
    private val model: ModelInfo,
    private val structureDefinitions: List<StructureDefinition>,
    private val resolver: ModelClassResolver,
    private val settings: ModelInfoSettings = ModelInfoSettings(),
) {
    private val warningList = ArrayList<String>()

    /** Problems found while building, such as a context that names no FHIR type. */
    val warnings: List<String>
        get() = warningList

    val libraryName: String
        get() = "${model.name}Common"

    /** The Common library's CQL source. */
    fun build(): String {
        val fhir =
            requireNotNull(resolver.resolveCanonical(FHIR_STRUCTURE_DEFINITION + "Element")) {
                "The FHIR model is not available to resolve extension contexts"
            }
        val functions = structureDefinitions.filter { isIncluded(it) }.flatMap { functionsFor(it) }
        val unique = LinkedHashMap<Pair<String, String>, ExtensionFunction>()
        for (function in functions.sortedWith(compareBy({ it.name }, { it.contextType }))) {
            val key = function.name to function.contextType
            val existing = unique[key]
            if (existing == null) unique[key] = function
            else
                warn(
                    "Skipped ${function.name}(${function.contextType}) for ${function.extension.url}: " +
                        "${existing.extension.url} already defines it"
                )
        }
        warnOverloadsOnRelatedTypes(unique.values)
        return buildString {
            append("/*\n")
            append("@description: Fluent functions for the extensions defined in ")
            append("${model.name} ${model.version}\n")
            append("@comment: Generated from the IG's StructureDefinitions. Do not edit.\n")
            append("*/\n")
            append("library $libraryName version '${model.version}'\n\n")
            append("using ${fhir.model.name} version '${fhir.model.version}'\n")
            for (function in unique.values) {
                append('\n')
                append(function.source)
            }
        }
    }

    private fun isIncluded(sd: StructureDefinition): Boolean =
        sd.isExtension &&
            (settings.profiles[sd.url]?.isIncluded
                ?: sd.modelInfoExtensions["isIncluded"]?.asBoolean()
                ?: true)

    private fun functionsFor(sd: StructureDefinition): List<ExtensionFunction> {
        val root = sd.elements.firstOrNull { it.path == "Extension" && !it.isInSlice }
        val listElement = if (root?.isModifier == true) "modifierExtension" else "extension"
        val name = settings.profiles[sd.url]?.label ?: functionName(sd.name)
        val body = Body(sd, listElement)
        val contextTypes =
            sd.contexts.flatMap { context ->
                if (context.type != "element") {
                    warn("Skipped context ${context.type} '${context.expression}' of ${sd.url}")
                    return@flatMap emptyList()
                }
                val types = contextClasses(context.expression, listElement)
                if (types.isEmpty()) {
                    warn(
                        "Skipped context '${context.expression}' of ${sd.url}: no FHIR type " +
                            "with $listElement"
                    )
                }
                types
            }
        val distinctTypes = contextTypes.distinct()
        // A type a profile caps the extension on, if it derives from a context type, gets its own
        // function returning a single value: the IG's `Resource` context of doNotPerformReason
        // gives a list on DomainResource, and its cap on ServiceRequest a single value there.
        val cappedTypes =
            extensionSlices
                .filter { it.url == sd.url }
                .map { it.onType }
                .distinct()
                .filter { it !in distinctTypes && cappedAtOne(sd.url, it) }
                .filter { type ->
                    resolver.classChain(type).drop(1).any { it.qualifiedName in distinctTypes }
                }
        return (distinctTypes + cappedTypes).map { contextType ->
            ExtensionFunction(
                sd,
                name,
                contextType,
                body,
                isList = !cappedAtOne(sd.url, contextType),
            )
        }
    }

    /**
     * The FHIR classes an extension context names: a type, such as `Patient`, or an element path,
     * such as `Encounter.diagnosis`. Each must have [listElement].
     * - `Resource` means every resource that can carry extensions, so it maps to `DomainResource`.
     * - `Element` means any element, and resources too, so it maps to `Element` and
     *   `DomainResource`. Only a `BackboneElement` has `modifierExtension`, so a modifier extension
     *   maps to that in place of `Element`.
     */
    private fun contextClasses(expression: String, listElement: String): List<String> {
        val roots =
            when (expression) {
                "Resource" -> listOf("DomainResource")
                "Element" ->
                    listOf(
                        if (listElement == "modifierExtension") "BackboneElement" else "Element",
                        "DomainResource",
                    )
                else -> listOf(expression)
            }
        return roots.mapNotNull { root ->
            pathClass(root)?.takeIf { resolver.inheritedElement(it, listElement) != null }
        }
    }

    /** The FHIR class of an element [path] such as `Encounter.diagnosis`, or null if none. */
    @Suppress("ReturnCount")
    private fun pathClass(path: String): String? {
        val segments = path.split('.')
        var name =
            resolver.resolveCanonical(FHIR_STRUCTURE_DEFINITION + segments.first())?.qualifiedName
                ?: return null
        for (segment in segments.drop(1)) {
            val type = resolver.inheritedElement(name, segment)?.type?.itemType()
            name = (type as? ElementType.Named)?.qualifiedName ?: return null
        }
        return name
    }

    /**
     * Warns of functions with the same name for different extensions where one's type derives from
     * the other's: which extension a call reads then depends on its argument's static type.
     */
    private fun warnOverloadsOnRelatedTypes(functions: Collection<ExtensionFunction>) {
        val byName = functions.groupBy { it.name }
        for (sub in functions) {
            val ancestors = resolver.classChain(sub.contextType).drop(1).map { it.qualifiedName }
            byName
                .getValue(sub.name)
                .filter { it.extension.url != sub.extension.url && it.contextType in ancestors }
                .forEach { base ->
                    warn(
                        "${sub.name}(${sub.contextType}) reads ${sub.extension.url}, but " +
                            "${base.name}(${base.contextType}) reads ${base.extension.url}"
                    )
                }
        }
    }

    /** How a function reads its extension: its url, value or sub-extensions, and cardinality. */
    private inner class Body(private val sd: StructureDefinition, private val listElement: String) {
        private val valueType = valueType("Extension")
        private val subExtensions =
            sd.elements
                .filter { it.path == "Extension.extension" && it.sliceName != null }
                .filter { it.max != "0" }
                .map { slice ->
                    val id = slice.id
                    SubExtension(
                        name = slice.sliceName!!,
                        url = subExtensionUrl(slice),
                        valueType = valueType(id),
                        isList = slice.max != "1",
                    )
                }

        /**
         * The url a sub-extension carries: its `url` element's fixed value, or else the extension
         * the slice is typed with, as `Extension(<canonical>)`. Failing both, the slice name.
         */
        private fun subExtensionUrl(slice: ElementDefinition): String {
            val sliceName = slice.sliceName!!
            return sd.elements.firstOrNull { it.id == "${slice.id}.url" }?.fixedUri
                ?: slice.types.flatMap { it.profiles }.firstOrNull()?.substringBefore('|')
                ?: sliceName.also {
                    warn(
                        "No url for sub-extension '$sliceName' of ${sd.url}: " +
                            "used the slice name"
                    )
                }
        }

        fun source(parameter: String, isList: Boolean): String {
            val select = "$parameter.$listElement E where E.url.value = ${stringLiteral(sd.url)}"
            return when {
                subExtensions.isNotEmpty() -> {
                    val tuple =
                        subExtensions.joinToString(",\n", "{\n", "\n    }") {
                            "      ${identifier(it.name)}: ${it.expression()}"
                        }
                    if (isList) "  ($select) E\n    return $tuple"
                    else "  (singleton from ($select)) E\n    return $tuple"
                }
                valueType != null ->
                    if (isList) "  ($select) E\n    return ${valueType.of("E.value")}"
                    else "  ${valueType.of("(singleton from ($select)).value")}"
                isList -> "  $select"
                else -> "  singleton from ($select)"
            }
        }

        /**
         * The type of the `value[x]` of the extension at [path], or null if it has none. Only the
         * types `Extension.value` allows can be cast to; any other is dropped with a warning, and
         * with none left the value is returned as it is.
         */
        private fun valueType(path: String): ValueType? {
            val element =
                sd.elements.firstOrNull { it.id == "$path.value[x]" && it.max != "0" }
                    ?: return null
            val types =
                element.types
                    .mapNotNull { type ->
                        val name = typeName(type.code)
                        if (name == null || name !in extensionValueTypes) {
                            warn(
                                "Dropped value type '${type.code}' of $path in ${sd.url}: " +
                                    "not a type of Extension.value"
                            )
                        }
                        name?.takeIf { it in extensionValueTypes }
                    }
                    .distinct()
            return ValueType(
                when (types.size) {
                    0 -> null
                    1 -> types.single()
                    else -> types.joinToString(", ", "Choice<", ">")
                }
            )
        }
    }

    /** An extension's value: cast to [cast], or returned as it is when that is null. */
    private class ValueType(val cast: String?) {
        fun of(value: String): String = if (cast == null) value else "$value as $cast"
    }

    private class SubExtension(
        val name: String,
        val url: String,
        val valueType: ValueType?,
        val isList: Boolean,
    ) {
        fun expression(): String {
            val select = "E.extension S where S.url.value = ${stringLiteral(url)}"
            return when {
                valueType == null && isList -> select
                valueType == null -> "singleton from ($select)"
                isList -> "($select) S return ${valueType.of("S.value")}"
                else -> valueType.of("(singleton from ($select)).value")
            }
        }
    }

    private class ExtensionFunction(
        val extension: StructureDefinition,
        val name: String,
        val contextType: String,
        val body: Body,
        val isList: Boolean,
    ) {
        val source: String
            get() {
                val parameter = identifier(parameterName(contextType))
                val title = commentText(extension.title ?: extension.name)
                return buildString {
                    append("/*\n")
                    append("@description: Returns the [$title]")
                    append("(${commentText(extension.url)}) extension\n")
                    append("*/\n")
                    append("define fluent function ${functionIdentifier(name)}")
                    append("($parameter $contextType):\n")
                    append(body.source(parameter, isList))
                    append('\n')
                }
            }
    }

    /** A profile's slice of an extension: the FHIR class it is on and its cardinality. */
    private class ExtensionSlice(val url: String, val onType: String, val max: String?)

    private val extensionSlices: List<ExtensionSlice> by lazy {
        structureDefinitions
            .filter { !it.isExtension }
            .flatMap { it.elements }
            .filter { it.sliceName != null && it.path.substringAfterLast('.') in LIST_ELEMENTS }
            .flatMap { slice ->
                val onType = pathClass(slice.path.substringBeforeLast('.'))
                if (onType == null) emptyList()
                else
                    slice.types
                        .flatMap { it.profiles }
                        .map { ExtensionSlice(it.substringBefore('|'), onType, slice.max) }
            }
    }

    /**
     * True when the IG's profiles slice the extension on [contextType] itself and every such slice
     * caps it at 1. A cap on one type says nothing of another, even one it derives from: a Patient
     * profile's cap doesn't apply to a FamilyMemberHistory.
     */
    private fun cappedAtOne(url: String, contextType: String): Boolean {
        val slices = extensionSlices.filter { it.url == url && it.onType == contextType }
        return slices.isNotEmpty() && slices.all { it.max == "1" || it.max == "0" }
    }

    /** The types of `Extension.value`, the only ones an extension's value can be cast to. */
    private val extensionValueTypes: Set<String> by lazy {
        when (val type = resolver.inheritedElement(FHIR_EXTENSION, "value")?.type) {
            is ElementType.Choice ->
                type.choices.mapNotNull { (it as? ElementType.Named)?.qualifiedName }.toSet()
            is ElementType.Named -> setOf(type.qualifiedName)
            else -> emptySet()
        }
    }

    private fun typeName(code: String): String? =
        resolver.resolveCanonical(FHIR_STRUCTURE_DEFINITION + code)?.qualifiedName

    /** `USCoreRaceExtension` in a model named `USCore` becomes `race`. */
    private fun functionName(extensionName: String): String {
        var name = extensionName.filter { it.isLetterOrDigit() }
        val modelName = model.name.orEmpty()
        if (name.length > modelName.length && name.startsWith(modelName, ignoreCase = true)) {
            name = name.substring(modelName.length)
        }
        if (name.length > EXTENSION.length) name = name.removePrefix(EXTENSION)
        if (name.length > EXTENSION.length) name = name.removeSuffix(EXTENSION)
        return lowerCamel(name)
    }

    private fun warn(message: String) {
        warningList.add(message)
    }

    companion object {
        private const val FHIR_STRUCTURE_DEFINITION = "http://hl7.org/fhir/StructureDefinition/"
        private const val EXTENSION = "Extension"
        private const val FHIR_EXTENSION = "FHIR.Extension"
        private val LIST_ELEMENTS = setOf("extension", "modifierExtension")

        /** `Patient` becomes `patient`; `USCDIRequirement` becomes `uscdiRequirement`. */
        internal fun lowerCamel(name: String): String {
            val upper = name.takeWhile { it.isUpperCase() }.length
            return when {
                upper <= 1 -> name.replaceFirstChar { it.lowercaseChar() }
                upper == name.length -> name.lowercase()
                else -> name.substring(0, upper - 1).lowercase() + name.substring(upper - 1)
            }
        }

        /** `FHIR.Encounter.Diagnosis` becomes `diagnosis`. */
        private fun parameterName(qualifiedName: String): String =
            lowerCamel(qualifiedName.substringAfterLast('.'))

        private val IDENTIFIER = Regex("[A-Za-z_][A-Za-z0-9_]*")

        /** A name usable where the grammar takes an identifier, quoted if it is a keyword. */
        internal fun identifier(name: String): String =
            if (IDENTIFIER.matches(name) && name !in KEYWORDS) name else quoted(name)

        /**
         * The grammar takes most keywords as function names, so only a name that isn't an
         * identifier, or is one of the keywords it doesn't take, is quoted.
         */
        private fun functionIdentifier(name: String): String =
            if (IDENTIFIER.matches(name) && name !in NOT_FUNCTION_NAMES) name else quoted(name)

        /** The keywords `functionIdentifier` in `grammar/cql.g4` leaves out. */
        private val NOT_FUNCTION_NAMES = setOf("Choice", "external", "returns")

        /** Text for a block comment, which a `*` followed by `/` would end. */
        private fun commentText(text: String): String = text.replace("*/", "* /")

        private fun quoted(name: String): String =
            "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        private fun stringLiteral(value: String): String =
            "'" + value.replace("\\", "\\\\").replace("'", "\\'") + "'"

        /** CQL's keywords, from `grammar/cql.g4`. */
        private val KEYWORDS =
            ("Choice Code Concept Interval List Tuple after aggregate all and as asc ascending " +
                    "before between by called case cast code codesystem codesystems collapse " +
                    "concept contains context convert date day days default define desc " +
                    "descending difference display distinct div duration during else end ends " +
                    "except exists expand external false flatten fluent from function hour hours " +
                    "if implies in include includes intersect is let library maximum meets " +
                    "millisecond milliseconds minimum minute minutes mod month months not null " +
                    "occurs of on or overlaps parameter per point predecessor private properly " +
                    "public return returns same second seconds singleton sort start starting " +
                    "starts successor such that then time timezone timezoneoffset to true union " +
                    "using valueset version week weeks when where width with within without xor " +
                    "year years")
                .split(' ')
                .toSet()
    }
}
