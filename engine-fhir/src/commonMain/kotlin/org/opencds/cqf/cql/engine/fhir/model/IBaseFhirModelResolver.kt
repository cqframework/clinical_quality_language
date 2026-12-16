package org.opencds.cqf.cql.engine.fhir.model

import org.opencds.cqf.cql.engine.model.ModelResolver
import org.opencds.cqf.cql.engine.runtime.ClassInstance
import org.opencds.cqf.fhir.context.FhirContext

interface IBaseFhirModelResolver : ModelResolver {
    val fhirContext: FhirContext

    /**
     * Converts a FHIR structure to its CQL equivalent.
     *
     * @param target The FHIR object to convert
     * @param expandPrimitivesAndEnumerationsWithNoValues Whether to convert a primitive/enumeration
     *   with no value to a structured instance with a null `value` child, or to null.
     * @param lazyComposites When true, composites convert each child only when it is read. Only
     *   safe for value-stable sources.
     */
    fun toCqlValue(
        target: Any?,
        expandPrimitivesAndEnumerationsWithNoValues: Boolean = false,
        lazyComposites: Boolean = false,
    ): ClassInstance?
}
