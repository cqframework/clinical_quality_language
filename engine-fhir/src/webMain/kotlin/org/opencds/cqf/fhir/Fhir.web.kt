package org.opencds.cqf.fhir

actual interface IBase

actual interface IBaseDatatype : IBase

actual interface ICompositeType : IBaseDatatype

actual interface IPrimitiveType<T> : IBaseDatatype

actual interface IIdType : IPrimitiveType<String>

actual interface IBaseCoding : IBase

actual interface IBaseOperationOutcome : IBase

actual enum class FhirVersionEnum {
    DSTU2,
    DSTU2_HL7ORG,
    DSTU2_1,
    DSTU3,
    R4,
    R4B,
    R5,
}
