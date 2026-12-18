package org.opencds.cqf.cql.engine.fhir.converter

import org.hl7.fhir.instance.model.api.IBase
import org.hl7.fhir.instance.model.api.IBaseParameters
import org.hl7.fhir.instance.model.api.IPrimitiveType
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.DATA_ABSENT_REASON_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.EMPTY_LIST_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.EMPTY_TUPLE_EXT_URL
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.Tuple
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.dateTimeTypeName
import org.opencds.cqf.cql.engine.runtime.dateTypeName
import org.opencds.cqf.cql.engine.runtime.timeTypeName
import org.opencds.cqf.cql.engine.runtime.toCqlList

/**
 * Reads CQL values from FHIR Parameters, as [ParameterWriter] writes them, for the version-specific
 * type converters. The cqf-cqlType of each parameter or part says what CQL type its value is read
 * as. Parameters or parts that share a name, or whose cqf-cqlType is a List type, are a List, and
 * the `element` parts of a parameter or part whose type is a List type are the elements of a List
 * within a List.
 */
internal class ParameterReader(private val converter: BaseFhirTypeConverter) {

    fun toCqlParameters(parameters: IBaseParameters): Map<String, Value?> {
        return readNamed(converter.parametersOf(parameters))
    }

    /** The value of a parameter or part, as the CQL type [cqlType] when one is given. */
    fun read(node: IBase, cqlType: String?): Value? {
        val value = converter.valueOf(node)
        return when {
            value == null && CqlTypeSpecifiers.isList(cqlType) ->
                readElements(converter.partsOf(node), CqlTypeSpecifiers.elementTypeOf(cqlType))
            value == null && converter.partsOf(node).isNotEmpty() ->
                Tuple(readNamed(converter.partsOf(node)))
            value == null && CqlTypeSpecifiers.isInterval(cqlType) -> boundlessInterval(cqlType)
            value == null && CqlTypeSpecifiers.isTuple(cqlType) -> Tuple()
            value == null || isDataAbsent(value) -> null
            hasExtension(value, EMPTY_TUPLE_EXT_URL) -> Tuple()
            hasExtension(value, EMPTY_LIST_EXT_URL) -> emptyList<Value?>().toCqlList()
            else -> converter.toCqlValue(value, cqlType)
        }
    }

    /** The values of parameters or parts, by name, with the ones that share a name as a List. */
    private fun readNamed(nodes: kotlin.collections.List<IBase>): Map<String, Value?> {
        val byName = LinkedHashMap<String, MutableList<IBase>>()
        for (node in nodes) {
            byName.getOrPut(converter.nameOf(node) ?: "") { mutableListOf() }.add(node)
        }
        return byName.mapValuesTo(LinkedHashMap()) { readList(it.value) }
    }

    private fun readList(nodes: kotlin.collections.List<IBase>): Value? {
        val cqlType = converter.cqlTypeOf(nodes.first())
        return if (nodes.size == 1 && !CqlTypeSpecifiers.isList(cqlType)) {
            read(nodes.single(), cqlType)
        } else {
            readElements(nodes, CqlTypeSpecifiers.elementTypeOf(cqlType))
        }
    }

    /**
     * The List whose elements are [nodes], each read as [elementType], or an empty List when
     * [nodes] is a single entry with cqf-isEmptyList.
     */
    private fun readElements(nodes: kotlin.collections.List<IBase>, elementType: String?): Value {
        val first = nodes.firstOrNull()?.let { converter.valueOf(it) }
        return if (nodes.size == 1 && first != null && hasExtension(first, EMPTY_LIST_EXT_URL)) {
            emptyList<Value?>().toCqlList()
        } else {
            nodes.map { read(it, elementType) }.toCqlList()
        }
    }

    /**
     * The Interval of a Range or Period with no bounds, which has no value in FHIR: a Range with
     * neither bound is unknown at both ends, and a Period with neither start nor end starts at an
     * unknown time and is ongoing.
     */
    private fun boundlessInterval(cqlType: String?): Interval? {
        val pointType = CqlTypeSpecifiers.pointTypeOf(cqlType) ?: return null
        val isPeriod =
            pointType == dateTypeName || pointType == dateTimeTypeName || pointType == timeTypeName
        return Interval(null, false, null, isPeriod, pointType)
    }

    private fun isDataAbsent(value: IBase): Boolean {
        return value is IPrimitiveType<*> &&
            value.value == null &&
            hasExtension(value, DATA_ABSENT_REASON_EXT_URL)
    }

    private fun hasExtension(value: IBase, url: String): Boolean {
        return converter.extensionValue(value, url) != null
    }
}
