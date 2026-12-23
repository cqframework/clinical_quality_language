package org.opencds.cqf.cql.engine.fhir.searchparam

import org.opencds.cqf.fhir.context.FhirContext
import org.opencds.cqf.fhir.context.RuntimeSearchParam
import org.opencds.cqf.fhir.rest.api.RestSearchParameterTypeEnum

actual class SearchParameterResolver actual constructor(fhirContext: FhirContext) {
    actual fun getSearchParameterDefinition(dataType: String?, path: String?): RuntimeSearchParam? =
        TODO()

    actual fun getSearchParameterDefinition(
        dataType: String?,
        path: String?,
        paramType: RestSearchParameterTypeEnum?,
    ): RuntimeSearchParam? = TODO()
}
