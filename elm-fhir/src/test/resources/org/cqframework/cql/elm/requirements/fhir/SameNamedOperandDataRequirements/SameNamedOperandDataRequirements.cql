library SameNamedOperandDataRequirements

using FHIR version '4.0.1'

include FHIRHelpers version '4.0.1'

context Patient

// #2041: outer passes a property of its operand to inner, whose operand has the same name, so the
// value in inner's argument is outer's
define function inner(value FHIR.string):
  value.value

define function outer(value FHIR.CodeableConcept):
  inner(value.text)

define "Condition Texts":
  [Condition] C return outer(C.code)
