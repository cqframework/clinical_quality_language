package org.opencds.cqf.fhir

/*
 * Multiplatform interfaces for FHIR structures.
 */

expect interface IBase

expect interface IBaseDatatype : IBase

expect interface ICompositeType : IBaseDatatype

expect interface IPrimitiveType<T> : IBaseDatatype

expect interface IIdType : IPrimitiveType<String>

expect interface IBaseCoding : IBase

expect interface IBaseOperationOutcome : IBase

expect enum class FhirVersionEnum {
    DSTU2,
    DSTU2_HL7ORG,
    DSTU2_1,
    DSTU3,
    R4,
    R4B,
    R5,
}
