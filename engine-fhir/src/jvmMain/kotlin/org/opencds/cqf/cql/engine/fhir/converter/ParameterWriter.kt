package org.opencds.cqf.cql.engine.fhir.converter

import org.hl7.fhir.instance.model.api.IBase
import org.hl7.fhir.instance.model.api.IBaseParameters
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.List
import org.opencds.cqf.cql.engine.runtime.Long
import org.opencds.cqf.cql.engine.runtime.Tuple
import org.opencds.cqf.cql.engine.runtime.Value

/**
 * Writes CQL values to FHIR Parameters, for the version-specific type converters, which give it the
 * version's Parameters structures. [ParameterReader] reads them back. This follows Using CQL with
 * FHIR (Conformance Requirements 4.3 and 4.4).
 *
 * Each value is one `Parameters.parameter`, or one `part` of a parameter for a Tuple element, named
 * for it. The cqf-cqlType extension on the parameter or part gives the CQL type of its value, as a
 * CQL type specifier, since the extension may not appear on the value itself. Reading back, it says
 * what the FHIR value is in CQL where the FHIR value alone doesn't: whether a Range holds Integers,
 * Longs, Decimals or Quantities, whether a Period holds Dates, DateTimes or Times, and that an R4
 * string holds a Long.
 * - A null is a boolean with no value and a data-absent-reason of unknown.
 * - A List is one parameter or part per element, each with the List's type, so that a List of one
 *   element reads back as a List.
 * - A List that is an element of a List is a parameter or part whose parts, named `element`, are
 *   its elements, at any depth. These `element` parts have no cqf-cqlType: the List type of the
 *   parameter gives their type.
 * - An empty List is a single entry, where its elements would otherwise be, that is a boolean with
 *   no value and cqf-isEmptyList. So `{ }` is one parameter with cqf-isEmptyList, and `{ { } }` is
 *   one parameter with one `element` part with cqf-isEmptyList.
 * - A Tuple is a parameter or part whose parts are its elements. An empty Tuple is a boolean with
 *   no value and cqf-isEmptyTuple, of type `Tuple { }`.
 * - Any other value is the FHIR value [FhirTypeConverter.toFhirType] gives, without the deprecated
 *   cqf-cqlType it puts on a Range, a Period or an R4 string for a Long.
 */
internal class ParameterWriter(private val converter: BaseFhirTypeConverter) {

    fun toFhirParameters(values: Map<String, Value?>): IBaseParameters {
        val parameters = converter.newParameters()
        for ((name, value) in values) {
            addParameter(parameters, name, value, null)
        }
        return parameters
    }

    fun addParameter(parameters: IBaseParameters, name: String, value: Value?, cqlType: String?) {
        writeNamed({ converter.addParameter(parameters, name) }, value, cqlType ?: typeOf(value))
    }

    /** A parameter, with no name, whose parts are the elements of [value]. */
    fun toFhirTuple(value: Tuple): IBase {
        val parameter = converter.addParameter(converter.newParameters(), null)
        converter.setCqlType(parameter, typeOf(value))
        write(parameter, value)
        return parameter
    }

    /**
     * Adds a parameter or part with [add] for [value], or one for each element when [value] is a
     * List, each with the cqf-cqlType [cqlType].
     */
    private fun writeNamed(add: () -> IBase, value: Value?, cqlType: String) {
        if (value is List) {
            writeElements(value) { add().also { converter.setCqlType(it, cqlType) } }
        } else {
            write(add().also { converter.setCqlType(it, cqlType) }, value)
        }
    }

    /**
     * Writes the elements of [list] to entries added with [add], one per element, or a single entry
     * with cqf-isEmptyList when [list] is empty.
     */
    private fun writeElements(list: List, add: () -> IBase) {
        if (!list.iterator().hasNext()) {
            converter.setParameterValue(add(), converter.emptyListValue())
            return
        }
        for (element in list) {
            write(add(), element)
        }
    }

    /** Writes [value] to the parameter or part [node], whose cqf-cqlType is already set. */
    private fun write(node: IBase, value: Value?) {
        when {
            value == null -> converter.setParameterValue(node, converter.dataAbsentValue())
            value is Tuple && value.elements.isEmpty() ->
                converter.setParameterValue(node, converter.emptyTupleValue())
            value is Tuple ->
                for ((key, element) in value.elements) {
                    writeNamed({ converter.addPart(node, key) }, element, typeOf(element))
                }
            value is List -> writeElements(value) { converter.addPart(node, ELEMENT) }
            value is Interval || value is Long ->
                converter.setParameterValue(
                    node,
                    converter.removeCqlType(converter.toFhirType(value)!!),
                )
            else -> converter.setParameterValue(node, converter.toFhirType(value)!!)
        }
    }

    /** The type of [value], or `System.Any` for a null, whose type the value doesn't give. */
    private fun typeOf(value: Value?): String = CqlTypeSpecifiers.of(value) ?: CqlTypeSpecifiers.ANY

    companion object {
        /** The name of the parts that hold the elements of a List within a List. */
        const val ELEMENT = "element"
    }
}
