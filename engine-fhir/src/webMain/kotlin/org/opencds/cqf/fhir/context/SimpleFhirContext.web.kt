package org.opencds.cqf.fhir.context

import org.cqframework.cql.cql2elm.model.Model

open class SimpleFhirContext(val model: Model, private val version: IFhirVersion) : FhirContext() {
    override fun getVersion(): IFhirVersion = version
}
