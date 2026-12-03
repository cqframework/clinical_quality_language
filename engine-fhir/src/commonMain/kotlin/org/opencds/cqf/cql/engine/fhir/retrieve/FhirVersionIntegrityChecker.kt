package org.opencds.cqf.cql.engine.fhir.retrieve

import org.opencds.cqf.cql.engine.fhir.exception.FhirVersionMisMatchException
import org.opencds.cqf.fhir.context.FhirVersionEnum

interface FhirVersionIntegrityChecker {
    @Throws(FhirVersionMisMatchException::class)
    fun validateFhirVersionIntegrity(fhirVersion: FhirVersionEnum)

    val fhirVersion: FhirVersionEnum
}
