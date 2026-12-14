package org.opencds.cqf.cql.engine.fhir.searchparam

import org.opencds.cqf.fhir.context.FhirContext
import org.opencds.cqf.fhir.context.RuntimeSearchParam
import org.opencds.cqf.fhir.rest.api.RestSearchParameterTypeEnum

expect class SearchParameterResolver(fhirContext: FhirContext) {
    fun getSearchParameterDefinition(dataType: String?, path: String?): RuntimeSearchParam?

    fun getSearchParameterDefinition(
        dataType: String?,
        path: String?,
        paramType: RestSearchParameterTypeEnum?,
    ): RuntimeSearchParam?
}
