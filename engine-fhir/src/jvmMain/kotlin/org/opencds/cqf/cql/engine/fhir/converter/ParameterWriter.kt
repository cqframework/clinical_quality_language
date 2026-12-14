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
 * version's Parameters structures. [ParameterReader] reads them back.
 *
 * Each value is one `Parameters.parameter`, or one `part` of a parameter for a Tuple element, named
 * for it. The cqf-cqlType extension on the parameter or part gives the CQL type of its value, since
 * the extension may not appear on the value itself. Reading back, it says what the FHIR value is in
 * CQL where the FHIR value alone doesn't: whether a Range holds Integers, Longs, Decimals or
 * Quantities, whether a Period holds Dates, DateTimes or Times, and that an R4 string holds a Long.
 * - A null is a boolean with no value and a data-absent-reason of unknown.
 * - A List is one parameter or part per element, each with the List's type, so that a List of one
 *   element reads back as a List. An empty List is one boolean with no value and cqf-isEmptyList.
 * - A Tuple is a parameter or part whose parts are its elements. An empty Tuple is a boolean with
 *   no value and cqf-isEmptyTuple.
 * - A List within a List has no FHIR representation, and is written as CQL text.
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
        writeNamed(
            { converter.addParameter(parameters, name) },
            value,
            cqlType ?: CqlTypeSpecifiers.of(value),
        )
    }

    /** A parameter, with no name, whose parts are the elements of [value]. */
    fun toFhirTuple(value: Tuple): IBase {
        val parameter = converter.addParameter(converter.newParameters(), null)
        write(parameter, value, CqlTypeSpecifiers.of(value))
        return parameter
    }

    /**
     * Adds a parameter or part with [add] for [value], or one for each element when [value] is a
     * non-empty List, each with the cqf-cqlType [cqlType].
     */
    private fun writeNamed(add: () -> IBase, value: Value?, cqlType: String?) {
        if (value !is List || !value.iterator().hasNext()) {
            write(add(), value, cqlType)
            return
        }
        for (element in value) {
            write(add(), element, cqlType)
        }
    }

    private fun write(node: IBase, value: Value?, cqlType: String?) {
        converter.setCqlType(node, cqlType)
        when {
            value == null -> converter.setParameterValue(node, converter.dataAbsentValue())
            value is Tuple && value.elements.isEmpty() ->
                converter.setParameterValue(node, converter.emptyTupleValue())
            value is Tuple ->
                for ((key, element) in value.elements) {
                    writeNamed(
                        { converter.addPart(node, key) },
                        element,
                        CqlTypeSpecifiers.of(element),
                    )
                }
            value is List && !value.iterator().hasNext() ->
                converter.setParameterValue(node, converter.emptyListValue())
            value is List -> converter.setParameterValue(node, converter.toCqlText(value)!!)
            value is Interval || value is Long ->
                converter.setParameterValue(
                    node,
                    converter.removeCqlType(converter.toFhirType(value)!!),
                )
            else -> converter.setParameterValue(node, converter.toFhirType(value)!!)
        }
    }
}
