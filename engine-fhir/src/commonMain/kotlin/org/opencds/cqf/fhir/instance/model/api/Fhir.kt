package org.opencds.cqf.fhir.instance.model.api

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
