library TestChoiceDispatchConversions

using FHIR version '4.0.1'

include FHIRHelpers version '4.0.1' called FHIRHelpers

// #1872: FHIRHelpers.ToQuantity(FHIR.Quantity) also converts a FHIR.Age, so f takes every type
// of the choice: no warning, and nothing to dispatch
define function f(q System.Quantity): q
define function g(c Choice<FHIR.Age, FHIR.Quantity>): f(c)

// Each choice argument that the overload takes only some types of is warned of
define function m(a Integer, b Integer): a
define function viaM(x Choice<Integer, String>, y Choice<Integer, Boolean>): m(x, y)
