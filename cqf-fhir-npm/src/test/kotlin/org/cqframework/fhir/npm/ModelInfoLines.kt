package org.cqframework.fhir.npm

import org.hl7.elm_modelinfo.r1.ChoiceTypeSpecifier
import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ClassInfoElement
import org.hl7.elm_modelinfo.r1.ListTypeSpecifier
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.elm_modelinfo.r1.NamedTypeSpecifier
import org.hl7.elm_modelinfo.r1.TypeSpecifier

/**
 * A model as sorted lines, one per class, element, search, conversion and so on, with every type
 * spelled one way. Two models that compile the same give the same lines however their XML is
 * written, so a line-by-line diff shows only real differences.
 */
internal fun ModelInfo.lines(): List<String> {
    val out = ArrayList<String>()
    out +=
        "model " +
            attributes(
                "name" to name,
                "version" to version,
                "url" to url,
                "targetUrl" to targetUrl,
                "targetQualifier" to targetQualifier,
                "patientClassName" to patientClassName,
                "patientBirthDatePropertyName" to patientBirthDatePropertyName,
            )
    requiredModelInfo.forEach { out += "requires ${it.name} ${it.version}" }
    for (c in typeInfo.filterIsInstance<ClassInfo>()) {
        out += classLines(c)
    }
    conversionInfo.forEach { out += "conversion ${it.fromType} -> ${it.toType} ${it.functionName}" }
    for (context in contextInfo) {
        val type = context.contextType?.let { "${it.namespace ?: it.modelName}.${it.name}" }
        out +=
            "context ${context.name} " +
                attributes(
                    "type" to type,
                    "keyElement" to context.keyElement,
                    "birthDateElement" to context.birthDateElement,
                )
    }
    return out.sorted()
}

private fun classLines(c: ClassInfo): List<String> {
    val name = c.name!!
    val out = ArrayList<String>()
    out +=
        "class $name " +
            attributes(
                "baseType" to c.baseType,
                "identifier" to c.identifier,
                "label" to c.label,
                "target" to c.target,
                "retrievable" to c.retrievable,
                "primaryCodePath" to c.primaryCodePath,
            )
    for (e in c.element) out += elementLines("$name.${e.name}", e)
    for (s in c.search) {
        val type = s.type ?: s.typeSpecifier?.let { spell(it) }
        out += "search $name.${s.name} path=${s.path} type=$type"
    }
    for (r in c.contextRelationship) {
        out += "relationship $name ${r.context} ${r.relatedKeyElement}"
    }
    return out
}

private fun elementLines(path: String, e: ClassInfoElement): List<String> {
    val out = ArrayList<String>()
    val type =
        e.elementTypeSpecifier?.let { spell(it) }
            ?: e.typeSpecifier?.let { spell(it) }
            ?: e.elementType
            ?: e.type
    out += "element $path : $type" + if (e.prohibited == true) " prohibited" else ""
    if (e.description != null || e.definition != null || e.comment != null) {
        out +=
            "description $path " +
                attributes(
                    "short" to e.description,
                    "definition" to e.definition,
                    "comment" to e.comment,
                )
    }
    e.binding?.let {
        out +=
            "binding $path " +
                attributes(
                    "name" to it.name,
                    "strength" to it.strength?.value(),
                    "description" to it.description,
                )
    }
    for (c in e.constraint) {
        val expression = c.expression.joinToString { x -> "${x.language}:${x.expression}" }
        out +=
            "constraint $path " +
                attributes(
                    "name" to c.name,
                    "severity" to c.severity,
                    "message" to c.message,
                    "expression" to expression,
                )
    }
    return out
}

private fun spell(spec: TypeSpecifier): String =
    when (spec) {
        is NamedTypeSpecifier -> "${spec.namespace ?: spec.modelName}.${spec.name}"
        is ListTypeSpecifier -> "List<${spec.elementType ?: spell(spec.elementTypeSpecifier!!)}>"
        is ChoiceTypeSpecifier ->
            spec.choice.map { spell(it) }.sorted().joinToString(",", "Choice<", ">")
        else -> spec.toString()
    }

private fun attributes(vararg pairs: Pair<String, Any?>): String =
    pairs
        .filter { it.second != null }
        .joinToString(" ") { (k, v) -> "$k=${v.toString().replace("\n", "\\n")}" }
