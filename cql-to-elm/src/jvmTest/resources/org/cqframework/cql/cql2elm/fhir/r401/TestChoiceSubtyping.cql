library TestChoiceSubtyping

using FHIR version '4.0.1'

include FHIRHelpers version '4.0.1' called FHIRHelpers

context Patient

// #1831, #1872: a choice whose types all derive from a type is that type

define fluent function domain(r DomainResource): 'domain'

define function domainOnly(r Choice<AllergyIntolerance, Condition>):
  r.domain()

define fluent function kind(r DomainResource): 'domain'
define fluent function kind(c Condition): 1

// kind(DomainResource) takes every type of the choice, so it is chosen over kind(Condition)
define function overloaded(r Choice<AllergyIntolerance, Condition>):
  r.kind()

define function asBase(r Choice<AllergyIntolerance, Condition>):
  r as DomainResource

define function castBase(r Choice<AllergyIntolerance, Condition>):
  cast r as DomainResource

define function isBase(r Choice<AllergyIntolerance, Condition>):
  r is DomainResource

define Union:
  [AllergyIntolerance] union [Condition]

define UnionCalls:
  Union R return R.domain()
