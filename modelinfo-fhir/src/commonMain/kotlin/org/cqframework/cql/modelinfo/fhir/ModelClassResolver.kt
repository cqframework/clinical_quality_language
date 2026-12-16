package org.cqframework.cql.modelinfo.fhir

import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ContextInfo
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.elm_modelinfo.r1.ModelSpecifier

/** A class in another model, with the model that owns it. */
class ResolvedClass(val model: ModelInfo, val classInfo: ClassInfo) {
    val qualifiedName: String
        get() = "${model.name}.${classInfo.name}"

    /**
     * The model as a required model names it: by name and version only, as published models do. CQL
     * 1.5 has no model qualifiers, so models resolve by name alone.
     */
    val modelSpecifier: ModelSpecifier
        get() = ModelSpecifier().withName(model.name).withVersion(model.version)
}

/**
 * How the builder sees the models it builds on. The builder never reads another model's XML; it
 * asks this for the class a canonical URL maps to, and for the classes and elements those inherit.
 */
interface ModelClassResolver {
    /** The class built for the StructureDefinition with this canonical URL, in whichever model. */
    fun resolveCanonical(url: String): ResolvedClass?

    /** The class with this qualified name, e.g. `FHIR.Patient` or `USCore.PatientProfile`. */
    fun resolveClass(qualifiedName: String): ResolvedClass?

    /** The contexts a model built on these models can offer, e.g. Patient. */
    fun contexts(): List<ContextInfo>
}

/** The element called [elementName] on this class or the nearest class it inherits from. */
@Suppress("ReturnCount")
internal fun ModelClassResolver.inheritedElement(
    classQualifiedName: String,
    elementName: String,
): InheritedElement? {
    for (current in classChain(classQualifiedName)) {
        val element = current.classInfo.element.firstOrNull { it.name == elementName } ?: continue
        val type = ElementType.of(element, current.model.name!!) ?: return null
        return InheritedElement(current, type)
    }
    return null
}

/** An element found on a class or one of the classes it inherits from. */
internal class InheritedElement(val owner: ResolvedClass, val type: ElementType)

/** The first `primaryCodePath` on this class or the classes it inherits from. */
internal fun ModelClassResolver.inheritedPrimaryCodePath(classQualifiedName: String): String? =
    classChain(classQualifiedName).firstNotNullOfOrNull { it.classInfo.primaryCodePath }

/** This class followed by each class it inherits from, across models. */
internal fun ModelClassResolver.classChain(classQualifiedName: String): Sequence<ResolvedClass> =
    sequence {
        var current = resolveClass(classQualifiedName)
        val seen = HashSet<String>()
        while (current != null && seen.add(current.qualifiedName)) {
            yield(current)
            val base = current.classInfo.baseType ?: break
            current = resolveClass(base) ?: resolveClass("${current.model.name}.$base")
        }
    }

/** A [ModelClassResolver] over models that are already built, such as published model infos. */
class ModelInfoClassResolver(private val models: List<ModelInfo>) : ModelClassResolver {
    private val byIdentifier = HashMap<String, ResolvedClass>()
    private val byName = HashMap<String, ResolvedClass>()

    init {
        for (model in models) {
            for (classInfo in model.typeInfo.filterIsInstance<ClassInfo>()) {
                val resolved = ResolvedClass(model, classInfo)
                byName["${model.name}.${classInfo.name}"] = resolved
                classInfo.identifier?.let { byIdentifier.getOrPut(it) { resolved } }
            }
        }
    }

    override fun resolveCanonical(url: String): ResolvedClass? =
        resolveUnversioned(url.substringBefore('|'))

    private fun resolveUnversioned(url: String): ResolvedClass? =
        byIdentifier[url]
            ?: models.firstNotNullOfOrNull { model ->
                val prefix = "${model.url}/StructureDefinition/"
                if (url.startsWith(prefix)) byName["${model.name}.${url.removePrefix(prefix)}"]
                else null
            }

    override fun resolveClass(qualifiedName: String): ResolvedClass? = byName[qualifiedName]

    override fun contexts(): List<ContextInfo> =
        models.flatMap { it.contextInfo }.distinctBy { it.name }
}
