library TestChoiceProperty

using FHIR version '4.0.1'

include FHIRHelpers version '4.0.1' called FHIRHelpers

context Patient

// #719: a property that only some of a choice's types have

// Warns: Immunization has no code
define function wrongProperty(vaccination Choice<Immunization, Procedure>):
  vaccination.code

// Warns: on a query alias over a union
define unionCodes:
  ([Immunization] union [Procedure]) V return V.code

// No warning: both types have status
define function everyType(vaccination Choice<Immunization, Procedure>):
  vaccination.status

// No warning: the type is tested first (#720)
define function guarded(vaccination Choice<Immunization, Procedure>):
  case when vaccination is Procedure then vaccination.code else null end

// No warning: Coalesce takes whichever is there
define function eitherCodeCoalesced(vaccination Choice<Immunization, Procedure>):
  Coalesce(vaccination.vaccineCode, vaccination.code)

// No warning: nor does or
define function eitherCode(vaccination Choice<Immunization, Procedure>):
  vaccination.vaccineCode is not null or vaccination.code is not null

// Warns, in innerCode: a function first compiled from inside Coalesce isn't covered by it
define function callsInner(vaccination Choice<Immunization, Procedure>):
  Coalesce(innerCode(vaccination), vaccination.code)

define function innerCode(vaccination Choice<Immunization, Procedure>):
  vaccination.code
