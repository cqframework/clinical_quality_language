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
 * - A function returns a single value when every profile in the IG that slices the extension caps
 *   it at 1, and a list otherwise. A sub-extension is a list unless the extension caps it at 1.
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
        return sd.contexts.mapNotNull { context ->
            if (context.type != "element") {
                warn("Skipped context ${context.type} '${context.expression}' of ${sd.url}")
                return@mapNotNull null
            }
            val contextType = contextClass(context.expression, listElement)
            if (contextType == null) {
                warn(
                    "Skipped context '${context.expression}' of ${sd.url}: no FHIR type " +
                        "with $listElement"
                )
                return@mapNotNull null
            }
            ExtensionFunction(sd, name, contextType, body)
        }
    }

    /**
     * The FHIR class an extension context names: a type, such as `Patient`, or an element path,
     * such as `Encounter.diagnosis`. It must have [listElement]; a context of `Resource` means
     * every resource that can carry extensions, so it maps to `DomainResource`.
     */
    @Suppress("ReturnCount")
    private fun contextClass(expression: String, listElement: String): String? {
        val segments = expression.split('.')
        val root = if (expression == "Resource") "DomainResource" else segments.first()
        var name =
            resolver.resolveCanonical(FHIR_STRUCTURE_DEFINITION + root)?.qualifiedName
                ?: return null
        for (segment in segments.drop(1)) {
            val type = resolver.inheritedElement(name, segment)?.type?.itemType()
            name = (type as? ElementType.Named)?.qualifiedName ?: return null
        }
        return if (resolver.inheritedElement(name, listElement) != null) name else null
    }

    /** How a function reads its extension: its url, value or sub-extensions, and cardinality. */
    private inner class Body(private val sd: StructureDefinition, private val listElement: String) {
        private val isList = !cappedAtOne(sd.url)
        private val valueType = valueType("Extension")
        private val subExtensions =
            sd.elements
                .filter { it.path == "Extension.extension" && it.sliceName != null }
                .filter { it.max != "0" }
                .map { slice ->
                    val id = slice.id
                    SubExtension(
                        name = slice.sliceName!!,
                        url =
                            sd.elements.firstOrNull { it.id == "$id.url" }?.fixedUri
                                ?: slice.sliceName,
                        valueType = valueType(id),
                        isList = slice.max != "1",
                    )
                }

        fun source(parameter: String): String {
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
                    if (isList) "  ($select) E\n    return E.value as $valueType"
                    else "  (singleton from ($select)).value as $valueType"
                isList -> "  $select"
                else -> "  singleton from ($select)"
            }
        }

        /** The type of the `value[x]` of the extension at [path], or null if it has none. */
        private fun valueType(path: String): String? {
            val element =
                sd.elements.firstOrNull { it.id == "$path.value[x]" && it.max != "0" }
                    ?: return null
            val types = element.types.map { typeName(it.code) }.distinct()
            return when (types.size) {
                0 -> null
                1 -> types.single()
                else -> types.joinToString(", ", "Choice<", ">")
            }
        }
    }

    private class SubExtension(
        val name: String,
        val url: String,
        val valueType: String?,
        val isList: Boolean,
    ) {
        fun expression(): String {
            val select = "E.extension S where S.url.value = ${stringLiteral(url)}"
            return when {
                valueType == null && isList -> select
                valueType == null -> "singleton from ($select)"
                isList -> "($select) S return S.value as $valueType"
                else -> "(singleton from ($select)).value as $valueType"
            }
        }
    }

    private class ExtensionFunction(
        val extension: StructureDefinition,
        val name: String,
        val contextType: String,
        val body: Body,
    ) {
        val source: String
            get() {
                val parameter = identifier(parameterName(contextType))
                return buildString {
                    append("/*\n")
                    append("@description: Returns the [${extension.title ?: extension.name}]")
                    append("(${extension.url}) extension\n")
                    append("*/\n")
                    append("define fluent function ${functionIdentifier(name)}")
                    append("($parameter $contextType):\n")
                    append(body.source(parameter))
                    append('\n')
                }
            }
    }

    /** True when the IG's profiles slice the extension and every slice caps it at 1. */
    private fun cappedAtOne(url: String): Boolean {
        val slices =
            structureDefinitions
                .filter { !it.isExtension }
                .flatMap { it.elements }
                .filter { it.sliceName != null && it.path.substringAfterLast('.') in LIST_ELEMENTS }
                .filter { slice ->
                    slice.types.any { type -> type.profiles.any { it.substringBefore('|') == url } }
                }
        return slices.isNotEmpty() && slices.all { it.max == "1" || it.max == "0" }
    }

    private fun typeName(code: String): String =
        if (code.startsWith(SYSTEM_TYPE_PREFIX)) "System." + code.removePrefix(SYSTEM_TYPE_PREFIX)
        else
            resolver.resolveCanonical(FHIR_STRUCTURE_DEFINITION + code)?.qualifiedName
                ?: "FHIR.$code".also { warn("No FHIR type for value type '$code'") }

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
        private const val SYSTEM_TYPE_PREFIX = "http://hl7.org/fhirpath/System."
        private const val EXTENSION = "Extension"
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

        /** Function names may be keywords, so only a name that isn't an identifier is quoted. */
        private fun functionIdentifier(name: String): String =
            if (IDENTIFIER.matches(name)) name else quoted(name)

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
