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

// No warning: the where keeps only Procedures for the return
define function whereFiltered(L List<Choice<Immunization, Procedure>>):
  L V where V is Procedure and V.status = 'completed' return V.code

// No warning: only an Immunization reaches the else
define function ifElse(vaccination Choice<Immunization, Procedure>):
  if vaccination is Procedure then vaccination.code else vaccination.vaccineCode

define function caseElse(vaccination Choice<Immunization, Procedure>):
  case when vaccination is Procedure then vaccination.code else vaccination.vaccineCode end

// Warns: a Procedure that isn't completed reaches the else too
define function conjunctionElse(vaccination Choice<Immunization, Procedure>):
  if vaccination is Procedure and vaccination.status = 'completed' then vaccination.code
  else vaccination.vaccineCode

// Warns: the where tests another alias
define function otherAliasFiltered(L List<Choice<Immunization, Procedure>>):
  from L V, L W where W is Procedure return V.code

// Warns: only Procedures reach the return, and a Procedure has no vaccineCode
define function whereFilteredOtherProperty(L List<Choice<Immunization, Procedure>>):
  L V where V is Procedure return V.vaccineCode

// Warns: only Immunizations reach the return, and an Immunization has no code
define function whereFilteredOtherType(L List<Choice<Immunization, Procedure>>):
  L V where V is Immunization return V.code

// Warns: a MedicationAdministration reaches the else too, and has no vaccineCode
define function ifElseOfThree(v Choice<Immunization, Procedure, MedicationAdministration>):
  if v is Procedure then v.code else v.vaccineCode

define function caseElseOfThree(v Choice<Immunization, Procedure, MedicationAdministration>):
  case when v is Procedure then v.code else v.vaccineCode end
