package org.cqframework.cql.modelinfo.fhir

import org.hl7.elm_modelinfo.r1.ChoiceTypeSpecifier
import org.hl7.elm_modelinfo.r1.ClassInfoElement
import org.hl7.elm_modelinfo.r1.ListTypeSpecifier
import org.hl7.elm_modelinfo.r1.NamedTypeSpecifier
import org.hl7.elm_modelinfo.r1.TypeSpecifier

/**
 * The type of a class element, with every name qualified. ModelInfo can spell the same type several
 * ways (`elementType`, `elementTypeSpecifier`, a `NamedTypeSpecifier` with `modelName` or
 * `namespace`); this is the one form the builder compares and writes.
 */
internal sealed class ElementType {
    data class Named(val qualifiedName: String) : ElementType() {
        override fun toString(): String = qualifiedName
    }

    data class ListOf(val elementType: ElementType) : ElementType() {
        override fun toString(): String = "List<$elementType>"
    }

    /** Choices compare as a set, as CQL does. */
    data class Choice(val choices: List<ElementType>) : ElementType() {
        override fun equals(other: Any?): Boolean =
            other is Choice && choices.toSet() == other.choices.toSet()

        override fun hashCode(): Int = choices.toSet().hashCode()

        override fun toString(): String = choices.joinToString(",", "Choice<", ">")
    }

    /** The type of each item of a list, or this type itself. */
    fun itemType(): ElementType = if (this is ListOf) elementType else this

    /** This type with each named type in [replacements] replaced. */
    fun replace(replacements: Map<String, ElementType>): ElementType =
        when (this) {
            is Named -> replacements[qualifiedName] ?: this
            is ListOf -> ListOf(elementType.replace(replacements))
            is Choice -> Choice(choices.map { it.replace(replacements) })
        }

    /** Writes this type onto [element] the way published model infos do. */
    fun applyTo(element: ClassInfoElement) {
        when (this) {
            is Named -> element.elementType = qualifiedName
            else -> element.elementTypeSpecifier = toTypeSpecifier()
        }
    }

    fun toTypeSpecifier(): TypeSpecifier =
        when (this) {
            is Named ->
                NamedTypeSpecifier().also {
                    it.namespace = qualifiedName.substringBefore('.')
                    it.name = qualifiedName.substringAfter('.')
                }
            is ListOf ->
                ListTypeSpecifier().also {
                    if (elementType is Named) it.elementType = elementType.qualifiedName
                    else it.elementTypeSpecifier = elementType.toTypeSpecifier()
                }
            is Choice -> ChoiceTypeSpecifier().withChoice(choices.map { it.toTypeSpecifier() })
        }

    companion object {
        /** The type of [element], qualifying unqualified names with [modelName]. */
        fun of(element: ClassInfoElement, modelName: String): ElementType? =
            element.elementTypeSpecifier?.let { of(it, modelName) }
                ?: element.typeSpecifier?.let { of(it, modelName) }
                ?: element.elementType?.let { named(it, modelName) }
                ?: element.type?.let { named(it, modelName) }

        fun of(spec: TypeSpecifier, modelName: String): ElementType? =
            when (spec) {
                is NamedTypeSpecifier -> {
                    val namespace = spec.namespace ?: spec.modelName ?: modelName
                    spec.name?.let { Named("$namespace.$it") }
                }
                is ListTypeSpecifier ->
                    (spec.elementTypeSpecifier?.let { of(it, modelName) }
                            ?: spec.elementType?.let { named(it, modelName) })
                        ?.let { ListOf(it) }
                is ChoiceTypeSpecifier -> Choice(spec.choice.mapNotNull { of(it, modelName) })
                else -> null
            }

        private fun named(name: String, modelName: String): Named =
            Named(if (name.contains('.')) name else "$modelName.$name")
    }
}
