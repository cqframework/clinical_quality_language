/*
@description: Fluent functions for the extensions defined in QICore 6.0.0
@comment: Generated from the IG's StructureDefinitions. Do not edit.
*/
library QICoreCommon version '6.0.0'

using FHIR version '4.0.1'

/*
@description: Returns the [QICore Diagnosis Present on Admission](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-encounter-diagnosisPresentOnAdmission) extension
*/
define fluent function diagnosisPresentOnAdmission(diagnosis FHIR.Encounter.Diagnosis):
  (diagnosis.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-encounter-diagnosisPresentOnAdmission') E
    return E.value as FHIR.CodeableConcept

/*
@description: Returns the [QICore Do Not Perform Reason](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-doNotPerformReason) extension
*/
define fluent function doNotPerformReason(deviceRequest FHIR.DeviceRequest):
  (singleton from (deviceRequest.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-doNotPerformReason')).value as FHIR.CodeableConcept

/*
@description: Returns the [QICore Do Not Perform Reason](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-doNotPerformReason) extension
*/
define fluent function doNotPerformReason(domainResource FHIR.DomainResource):
  (domainResource.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-doNotPerformReason') E
    return E.value as FHIR.CodeableConcept

/*
@description: Returns the [QICore Do Not Perform Reason](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-doNotPerformReason) extension
*/
define fluent function doNotPerformReason(serviceRequest FHIR.ServiceRequest):
  (singleton from (serviceRequest.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-doNotPerformReason')).value as FHIR.CodeableConcept

/*
@description: Returns the [QICore IsElective](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-isElective) extension
*/
define fluent function isElective(serviceRequest FHIR.ServiceRequest):
  (serviceRequest.modifierExtension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-isElective') E
    return E.value as FHIR.boolean

/*
@description: Returns the [QI-Core Key Element Extension](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-keyelement) extension
*/
define fluent function keyElement(elementDefinition FHIR.ElementDefinition):
  (elementDefinition.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-keyelement') E
    return E.value as FHIR.boolean

/*
@description: Returns the [QI-Core Key Element Extension](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-keyelement) extension
*/
define fluent function keyElement(type FHIR.ElementDefinition.Type):
  (type.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-keyelement') E
    return E.value as FHIR.boolean

/*
@description: Returns the [QI-Core Key Element Extension](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-keyelement) extension
*/
define fluent function keyElement(canonical FHIR.canonical):
  (canonical.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-keyelement') E
    return E.value as FHIR.boolean

/*
@description: Returns the [QICore Not Done Reason](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-notDoneReason) extension
*/
define fluent function notDoneReason(domainResource FHIR.DomainResource):
  (domainResource.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-notDoneReason') E
    return E.value as FHIR.CodeableConcept

/*
@description: Returns the [QICore Not Done Reason](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-notDoneReason) extension
*/
define fluent function notDoneReason(observation FHIR.Observation):
  (singleton from (observation.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-notDoneReason')).value as FHIR.CodeableConcept

/*
@description: Returns the [QICore Not Done Recorded](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-recorded) extension
*/
define fluent function notDoneRecorded(communication FHIR.Communication):
  (singleton from (communication.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-recorded')).value as FHIR.dateTime

/*
@description: Returns the [QICore Not Done Recorded](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-recorded) extension
*/
define fluent function notDoneRecorded(domainResource FHIR.DomainResource):
  (domainResource.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-recorded') E
    return E.value as FHIR.dateTime

/*
@description: Returns the [QICore Not Done Recorded](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-recorded) extension
*/
define fluent function notDoneRecorded(medicationAdministration FHIR.MedicationAdministration):
  (singleton from (medicationAdministration.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-recorded')).value as FHIR.dateTime

/*
@description: Returns the [QICore Not Done Recorded](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-recorded) extension
*/
define fluent function notDoneRecorded(medicationDispense FHIR.MedicationDispense):
  (singleton from (medicationDispense.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-recorded')).value as FHIR.dateTime

/*
@description: Returns the [QICore Not Done Recorded](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-recorded) extension
*/
define fluent function notDoneRecorded(procedure FHIR.Procedure):
  (singleton from (procedure.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-recorded')).value as FHIR.dateTime

/*
@description: Returns the [QICore Not Done ValueSet](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-notDoneValueSet) extension
*/
define fluent function notDoneValueSet(codeableConcept FHIR.CodeableConcept):
  (singleton from (codeableConcept.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-notDoneValueSet')).value as FHIR.canonical

/*
@description: Returns the [QICore Appropriateness Score](http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-servicerequest-appropriatenessScore) extension
*/
define fluent function serviceRequestAppropriatenessScore(serviceRequest FHIR.ServiceRequest):
  (serviceRequest.extension E where E.url.value = 'http://hl7.org/fhir/us/qicore/StructureDefinition/qicore-servicerequest-appropriatenessScore') E
    return E.value as Choice<FHIR.code, FHIR.decimal>
