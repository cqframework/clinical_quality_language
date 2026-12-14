/*
@description: Fluent functions for the extensions defined in USCore 6.1.0
@comment: Generated from the IG's StructureDefinitions. Do not edit.
*/
library USCoreCommon version '6.1.0'

using FHIR version '4.0.1'

/*
@description: Returns the [US Core Birth Sex Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-birthsex) extension
*/
define fluent function birthSex(patient FHIR.Patient):
  (singleton from (patient.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-birthsex')).value as FHIR.code

/*
@description: Returns the [US Core Direct email Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-direct) extension
*/
define fluent function directEmail(contactPoint FHIR.ContactPoint):
  (contactPoint.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-direct') E
    return E.value as FHIR.boolean

/*
@description: Returns the [US Core Ethnicity Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-ethnicity) extension
*/
define fluent function ethnicity(familyMemberHistory FHIR.FamilyMemberHistory):
  (familyMemberHistory.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-ethnicity') E
    return {
      ombCategory: (singleton from (E.extension S where S.url.value = 'ombCategory')).value as FHIR.Coding,
      detailed: (E.extension S where S.url.value = 'detailed') S return S.value as FHIR.Coding,
      text: (singleton from (E.extension S where S.url.value = 'text')).value as FHIR.string
    }

/*
@description: Returns the [US Core Ethnicity Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-ethnicity) extension
*/
define fluent function ethnicity(patient FHIR.Patient):
  (singleton from (patient.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-ethnicity')) E
    return {
      ombCategory: (singleton from (E.extension S where S.url.value = 'ombCategory')).value as FHIR.Coding,
      detailed: (E.extension S where S.url.value = 'detailed') S return S.value as FHIR.Coding,
      text: (singleton from (E.extension S where S.url.value = 'text')).value as FHIR.string
    }

/*
@description: Returns the [US Core Ethnicity Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-ethnicity) extension
*/
define fluent function ethnicity(person FHIR.Person):
  (person.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-ethnicity') E
    return {
      ombCategory: (singleton from (E.extension S where S.url.value = 'ombCategory')).value as FHIR.Coding,
      detailed: (E.extension S where S.url.value = 'detailed') S return S.value as FHIR.Coding,
      text: (singleton from (E.extension S where S.url.value = 'text')).value as FHIR.string
    }

/*
@description: Returns the [US Core Ethnicity Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-ethnicity) extension
*/
define fluent function ethnicity(practitioner FHIR.Practitioner):
  (practitioner.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-ethnicity') E
    return {
      ombCategory: (singleton from (E.extension S where S.url.value = 'ombCategory')).value as FHIR.Coding,
      detailed: (E.extension S where S.url.value = 'detailed') S return S.value as FHIR.Coding,
      text: (singleton from (E.extension S where S.url.value = 'text')).value as FHIR.string
    }

/*
@description: Returns the [US Core Ethnicity Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-ethnicity) extension
*/
define fluent function ethnicity(relatedPerson FHIR.RelatedPerson):
  (relatedPerson.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-ethnicity') E
    return {
      ombCategory: (singleton from (E.extension S where S.url.value = 'ombCategory')).value as FHIR.Coding,
      detailed: (E.extension S where S.url.value = 'detailed') S return S.value as FHIR.Coding,
      text: (singleton from (E.extension S where S.url.value = 'text')).value as FHIR.string
    }

/*
@description: Returns the [US Core Gender Identity Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-genderIdentity) extension
*/
define fluent function genderIdentity(patient FHIR.Patient):
  (patient.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-genderIdentity') E
    return E.value as FHIR.CodeableConcept

/*
@description: Returns the [US Core Gender Identity Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-genderIdentity) extension
*/
define fluent function genderIdentity(person FHIR.Person):
  (person.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-genderIdentity') E
    return E.value as FHIR.CodeableConcept

/*
@description: Returns the [US Core Gender Identity Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-genderIdentity) extension
*/
define fluent function genderIdentity(practitioner FHIR.Practitioner):
  (practitioner.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-genderIdentity') E
    return E.value as FHIR.CodeableConcept

/*
@description: Returns the [US Core Gender Identity Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-genderIdentity) extension
*/
define fluent function genderIdentity(relatedPerson FHIR.RelatedPerson):
  (relatedPerson.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-genderIdentity') E
    return E.value as FHIR.CodeableConcept

/*
@description: Returns the [US Core Jurisdiction Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-jurisdiction) extension
*/
define fluent function jurisdiction(domainResource FHIR.DomainResource):
  (domainResource.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-jurisdiction') E
    return E.value as FHIR.CodeableConcept

/*
@description: Returns the [US Core Jurisdiction Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-jurisdiction) extension
*/
define fluent function jurisdiction(element FHIR.Element):
  (element.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-jurisdiction') E
    return E.value as FHIR.CodeableConcept

/*
@description: Returns the [US Core Extension Questionnaire URI](http://hl7.org/fhir/us/core/StructureDefinition/us-core-extension-questionnaire-uri) extension
*/
define fluent function questionnaireUri(canonical FHIR.canonical):
  (singleton from (canonical.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-extension-questionnaire-uri')).value as FHIR.uri

/*
@description: Returns the [US Core Race Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-race) extension
*/
define fluent function race(familyMemberHistory FHIR.FamilyMemberHistory):
  (familyMemberHistory.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-race') E
    return {
      ombCategory: (E.extension S where S.url.value = 'ombCategory') S return S.value as FHIR.Coding,
      detailed: (E.extension S where S.url.value = 'detailed') S return S.value as FHIR.Coding,
      text: (singleton from (E.extension S where S.url.value = 'text')).value as FHIR.string
    }

/*
@description: Returns the [US Core Race Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-race) extension
*/
define fluent function race(patient FHIR.Patient):
  (singleton from (patient.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-race')) E
    return {
      ombCategory: (E.extension S where S.url.value = 'ombCategory') S return S.value as FHIR.Coding,
      detailed: (E.extension S where S.url.value = 'detailed') S return S.value as FHIR.Coding,
      text: (singleton from (E.extension S where S.url.value = 'text')).value as FHIR.string
    }

/*
@description: Returns the [US Core Race Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-race) extension
*/
define fluent function race(person FHIR.Person):
  (person.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-race') E
    return {
      ombCategory: (E.extension S where S.url.value = 'ombCategory') S return S.value as FHIR.Coding,
      detailed: (E.extension S where S.url.value = 'detailed') S return S.value as FHIR.Coding,
      text: (singleton from (E.extension S where S.url.value = 'text')).value as FHIR.string
    }

/*
@description: Returns the [US Core Race Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-race) extension
*/
define fluent function race(practitioner FHIR.Practitioner):
  (practitioner.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-race') E
    return {
      ombCategory: (E.extension S where S.url.value = 'ombCategory') S return S.value as FHIR.Coding,
      detailed: (E.extension S where S.url.value = 'detailed') S return S.value as FHIR.Coding,
      text: (singleton from (E.extension S where S.url.value = 'text')).value as FHIR.string
    }

/*
@description: Returns the [US Core Race Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-race) extension
*/
define fluent function race(relatedPerson FHIR.RelatedPerson):
  (relatedPerson.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-race') E
    return {
      ombCategory: (E.extension S where S.url.value = 'ombCategory') S return S.value as FHIR.Coding,
      detailed: (E.extension S where S.url.value = 'detailed') S return S.value as FHIR.Coding,
      text: (singleton from (E.extension S where S.url.value = 'text')).value as FHIR.string
    }

/*
@description: Returns the [US Core Sex Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-sex) extension
*/
define fluent function sex(patient FHIR.Patient):
  (singleton from (patient.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-sex')).value as FHIR.code

/*
@description: Returns the [US Core Tribal Affiliation Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-tribal-affiliation) extension
*/
define fluent function tribalAffiliation(familyMemberHistory FHIR.FamilyMemberHistory):
  (familyMemberHistory.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-tribal-affiliation') E
    return {
      tribalAffiliation: (singleton from (E.extension S where S.url.value = 'tribalAffiliation')).value as FHIR.CodeableConcept,
      isEnrolled: (singleton from (E.extension S where S.url.value = 'isEnrolled')).value as FHIR.boolean
    }

/*
@description: Returns the [US Core Tribal Affiliation Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-tribal-affiliation) extension
*/
define fluent function tribalAffiliation(patient FHIR.Patient):
  (patient.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-tribal-affiliation') E
    return {
      tribalAffiliation: (singleton from (E.extension S where S.url.value = 'tribalAffiliation')).value as FHIR.CodeableConcept,
      isEnrolled: (singleton from (E.extension S where S.url.value = 'isEnrolled')).value as FHIR.boolean
    }

/*
@description: Returns the [US Core Tribal Affiliation Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-tribal-affiliation) extension
*/
define fluent function tribalAffiliation(person FHIR.Person):
  (person.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-tribal-affiliation') E
    return {
      tribalAffiliation: (singleton from (E.extension S where S.url.value = 'tribalAffiliation')).value as FHIR.CodeableConcept,
      isEnrolled: (singleton from (E.extension S where S.url.value = 'isEnrolled')).value as FHIR.boolean
    }

/*
@description: Returns the [US Core Tribal Affiliation Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-tribal-affiliation) extension
*/
define fluent function tribalAffiliation(practitioner FHIR.Practitioner):
  (practitioner.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-tribal-affiliation') E
    return {
      tribalAffiliation: (singleton from (E.extension S where S.url.value = 'tribalAffiliation')).value as FHIR.CodeableConcept,
      isEnrolled: (singleton from (E.extension S where S.url.value = 'isEnrolled')).value as FHIR.boolean
    }

/*
@description: Returns the [US Core Tribal Affiliation Extension](http://hl7.org/fhir/us/core/StructureDefinition/us-core-tribal-affiliation) extension
*/
define fluent function tribalAffiliation(relatedPerson FHIR.RelatedPerson):
  (relatedPerson.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/us-core-tribal-affiliation') E
    return {
      tribalAffiliation: (singleton from (E.extension S where S.url.value = 'tribalAffiliation')).value as FHIR.CodeableConcept,
      isEnrolled: (singleton from (E.extension S where S.url.value = 'isEnrolled')).value as FHIR.boolean
    }

/*
@description: Returns the [US Core USCDI Requirement Extension](http://hl7.org/fhir/us/core/StructureDefinition/uscdi-requirement) extension
*/
define fluent function uscdiRequirement(elementDefinition FHIR.ElementDefinition):
  (elementDefinition.extension E where E.url.value = 'http://hl7.org/fhir/us/core/StructureDefinition/uscdi-requirement') E
    return E.value as FHIR.boolean
