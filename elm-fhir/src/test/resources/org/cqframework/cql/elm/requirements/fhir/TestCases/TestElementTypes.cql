library TestElementTypes

using FHIR version '4.0.1'

include FHIRHelpers version '4.0.1'

parameter "Contact" FHIR.Patient.Contact

context Patient

define "Contacts":
  Patient.contact

define "First Contact":
  First(Patient.contact)
