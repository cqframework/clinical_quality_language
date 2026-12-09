package org.cqframework.cql.modelinfo.fhir

import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ModelInfo

/**
 * Compares a generated model with a published one, class by class, and lists the differences.
 *
 * Published models name backbone classes by resource path (`Observation.Component`); generated ones
 * name them by profile (`BloodPressureProfile.Component`). Before comparing a class, the names of
 * its own profile's backbone classes are mapped to the resource-path names, in element types and
 * its base type, so the comparison sees only real differences. A reference to another profile's
 * backbone class is left as it is, so it shows as a difference.
 */
internal class ModelComparison(
    private val published: ModelInfo,
    private val generated: ModelInfo,
    /** The IG's extension definitions, which get no class in a Derived model. */
    private val extensionUrls: Set<String>,
) {
    private val modelName = generated.name!!
    private val publishedClasses = published.typeInfo.filterIsInstance<ClassInfo>()
    private val generatedClasses = generated.typeInfo.filterIsInstance<ClassInfo>()

    /** Generated backbone class name to the name a published model uses for it. */
    private val backboneNames: Map<String, String> =
        generatedClasses
            .filter { it.identifier == null }
            .associate { backbone ->
                val profile =
                    generatedClasses.single { it.name == backbone.name!!.substringBefore('.') }
                backbone.name!! to "${profile.target}.${backbone.name!!.substringAfter('.')}"
            }

    class Difference(val category: String, val className: String, val detail: String) {
        override fun toString(): String = "[$category] $className: $detail"
    }

    /** The differences as sorted, distinct lines, e.g. `[label] PatientProfile: ...`. */
    fun differenceLines(): List<String> =
        differences().map { it.toString().trimEnd() }.distinct().sorted()

    fun differences(): List<Difference> {
        val result = ArrayList<Difference>()
        val publishedByKey = publishedClasses.associateBy { key(it, isGenerated = false) }
        val generatedByKey = HashMap<String, ClassInfo>()
        for (c in generatedClasses) {
            val key = key(c, isGenerated = true)
            // Two profiles of one resource give two backbone classes that map to one published one
            generatedByKey.putIfAbsent(key, c)
            val p = publishedByKey[key]
            if (p == null) {
                result += Difference("only generated", c.name!!, "")
                continue
            }
            compareClass(p, c, result)
        }
        for ((key, p) in publishedByKey) {
            if (key !in generatedByKey) result += Difference(missingCategory(p), p.name!!, "")
        }
        compareContexts(result)
        return result
    }

    private fun compareContexts(result: MutableList<Difference>) {
        val pContexts = published.contextInfo.associateBy { it.name!! }
        val gContexts = generated.contextInfo.associateBy { it.name!! }
        for (name in pContexts.keys + gContexts.keys) {
            val p = pContexts[name]
            val g = gContexts[name]
            if (p == null || g == null) {
                result +=
                    Difference(
                        "context only ${if (p == null) "generated" else "published"}",
                        name,
                        "",
                    )
                continue
            }
            fun attr(attribute: String, pv: Any?, gv: Any?) {
                if (pv != gv)
                    result += Difference("context $attribute", name, "published $pv, generated $gv")
            }
            attr(
                "type",
                p.contextType?.let { ElementType.of(it, published.name!!) },
                g.contextType?.let { ElementType.of(it, modelName) },
            )
            attr("keyElement", p.keyElement, g.keyElement)
            attr("birthDateElement", p.birthDateElement, g.birthDateElement)
        }
    }

    private fun missingCategory(p: ClassInfo): String =
        when {
            p.identifier in extensionUrls -> "extension class"
            p.identifier == null &&
                p.baseType?.let { b -> b.startsWith("$modelName.") } == true &&
                p.name!!.substringAfterLast('.').first().isLowerCase() -> "slice class"
            else -> "only published"
        }

    private fun key(c: ClassInfo, isGenerated: Boolean): String =
        c.identifier ?: if (isGenerated) backboneNames.getValue(c.name!!) else c.name!!

    /**
     * The name a published model uses for [name]. With a [profile], only that profile's backbone
     * classes are mapped.
     */
    private fun normalize(name: String?, profile: String? = null): String? {
        if (name == null || !name.startsWith("$modelName.")) return name
        val local = name.removePrefix("$modelName.")
        val mapped =
            backboneNames[local]?.takeIf { profile == null || local.startsWith("$profile.") }
        return "$modelName.${mapped ?: local}"
    }

    private fun normalize(type: ElementType?, profile: String): ElementType? =
        when (type) {
            null -> null
            is ElementType.Named -> ElementType.Named(normalize(type.qualifiedName, profile)!!)
            is ElementType.ListOf -> ElementType.ListOf(normalize(type.elementType, profile)!!)
            is ElementType.Choice ->
                ElementType.Choice(type.choices.map { normalize(it, profile)!! })
        }

    private fun compareClass(p: ClassInfo, g: ClassInfo, result: MutableList<Difference>) {
        val name = p.name!!
        fun attr(attribute: String, pv: Any?, gv: Any?) {
            if (pv != gv) result += Difference(attribute, name, "published $pv, generated $gv")
        }
        if (p.identifier != null) {
            attr("name", p.name, g.name)
            attr("label", p.label, g.label)
            attr("target", p.target, g.target)
            attr("primaryCodePath", p.primaryCodePath, g.primaryCodePath)
        }
        val profile = g.name!!.substringBefore('.')
        attr("retrievable", p.retrievable, g.retrievable)
        attr("baseType", normalize(p.baseType), normalize(g.baseType, profile))

        val pElements = p.element.associateBy { it.name!! }
        val gElements = g.element.associateBy { it.name!! }
        for ((elementName, pe) in pElements) {
            val ge = gElements[elementName]
            if (ge == null) {
                result += Difference("element only published", name, elementName)
                continue
            }
            val pt = ElementType.of(pe, published.name!!)
            val gt = normalize(ElementType.of(ge, modelName), profile)
            if (pt != gt)
                result +=
                    Difference("element type", name, "$elementName: published $pt, generated $gt")
            if ((pe.prohibited ?: false) != (ge.prohibited ?: false)) {
                result += Difference("prohibited", name, elementName)
            }
        }
        for (elementName in gElements.keys - pElements.keys) {
            result += Difference("element only generated", name, elementName)
        }
    }
}
