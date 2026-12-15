library TestChoiceDispatch

using FHIR version '4.0.1'

include FHIRHelpers version '4.0.1' called FHIRHelpers

context Patient

// #1872: a choice argument that no single overload takes every type of is dispatched on its type

define fluent function kind(a AllergyIntolerance): 'allergy'
define fluent function kind(c Condition): 'condition'

// One overload equals each type
define function equalTypes(e Choice<AllergyIntolerance, Condition>):
  e.kind()

define fluent function size(q Quantity): 'quantity'
define fluent function size(p Period): 'period'

// Age only derives from Quantity
define function subtype(v Choice<Age, Period>):
  v.size()

define fluent function owner(q Quantity): 'quantity'
define fluent function owner(r DomainResource): 'resource'

// No overload equals either type, and neither takes both
define function noneEqual(v Choice<Age, Condition>):
  v.owner()

define fluent function onlyCondition(c Condition): 'condition'

// AllergyIntolerance has no overload: the call is left as resolved, with a warning
define function missing(e Choice<AllergyIntolerance, Condition>):
  e.onlyCondition()
