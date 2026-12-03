package org.opencds.cqf.fhir.instance.model.api

actual interface IBase

actual interface IBaseDatatype : IBase

actual interface ICompositeType : IBaseDatatype

actual interface IPrimitiveType<T> : IBaseDatatype

actual interface IIdType : IPrimitiveType<String>

actual interface IBaseCoding : IBase

actual interface IBaseOperationOutcome : IBase
