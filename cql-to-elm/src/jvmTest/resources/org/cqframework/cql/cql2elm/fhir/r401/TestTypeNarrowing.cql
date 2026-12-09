library TestTypeNarrowing

using FHIR version '4.0.1'

include FHIRHelpers version '4.0.1' called FHIRHelpers

context Patient

// #720: where a condition tests a value's type, the value has that type

// vaccineCode is only on Immunization, performed only on Procedure
define function vaccinationCode(vaccination Choice<Immunization, Procedure>):
  case
    when vaccination is Immunization then vaccination.vaccineCode
    when vaccination is Procedure then vaccination.code
    else null
  end

define function performed(vaccination Choice<Immunization, Procedure>):
  if vaccination is Procedure then vaccination.performed else null

// A property path, in a query
define quantities:
  [Observation] O
    return case when O.value is Quantity then O.value.unit else null end

// The type test in a conjunction
define function completedCode(vaccination Choice<Immunization, Procedure>):
  case
    when vaccination is Immunization and vaccination.status = 'completed'
      then vaccination.vaccineCode
    else null
  end

// An explicit cast gives the same ELM as before
define function explicitCast(vaccination Choice<Immunization, Procedure>):
  case when vaccination is Immunization then (vaccination as Immunization).vaccineCode else null end

// A test for another type still compiles
define function otherTest(vaccination Choice<Immunization, Procedure>):
  case when vaccination is Immunization then vaccination is Procedure else false end

// A function compiled on the way sees its own operand as declared
define function isProcedure(vaccination Choice<Immunization, Procedure>):
  vaccination is Procedure

define function callsAnother(vaccination Choice<Immunization, Procedure>):
  case when vaccination is Immunization then isProcedure(vaccination) else false end

// With a comparand, the items are values, not conditions, so nothing is narrowed
define function withComparand(vaccination Choice<Immunization, Procedure>):
  case vaccination is Immunization when true then 'yes' else 'no' end

// A function call on a reference, as a model's mapped property is reached through one
define function valueOf(o Observation): o.value

define function unitOf(o Observation):
  case when valueOf(o) is Quantity then valueOf(o).unit else null end
