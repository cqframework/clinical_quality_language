package org.opencds.cqf.cql.engine.fhir.converter

import org.opencds.cqf.fhir.instance.model.api.IBaseResource

/**
 * A FHIR Parameters resource of any version. On the JVM this is HAPI's
 * `org.hl7.fhir.instance.model.api.IBaseParameters`. It is declared here because cqf-fhir-api does
 * not yet have it; it belongs there.
 */
expect interface IBaseParameters : IBaseResource
