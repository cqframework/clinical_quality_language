library Issue1871

using QICore version '6.0.0'

include FHIRHelpers version '4.0.1'

context Patient

define function abatementIntervalMinimal(condition "ConditionEncounterDiagnosis"):
  if false then
    Interval[condition.abatement, @2000)
  else null as Interval<DateTime>

define function abatementInterval(condition "ConditionEncounterDiagnosis"):
  if condition.abatement is DateTime then
    Interval[condition.abatement as DateTime, condition.abatement as DateTime]
  else if condition.abatement is Quantity then
    Interval[Patient.birthDate + (condition.abatement as Quantity),
      Patient.birthDate + (condition.abatement as Quantity) + 1 year)
  else if condition.abatement is Interval<Quantity> then
    Interval[Patient.birthDate + (condition.abatement.low as Quantity),
      Patient.birthDate + (condition.abatement.high as Quantity) + 1 year)
  else if condition.abatement is Interval<DateTime> then
    Interval[condition.abatement.low, condition.abatement.high)
  else null as Interval<DateTime>
