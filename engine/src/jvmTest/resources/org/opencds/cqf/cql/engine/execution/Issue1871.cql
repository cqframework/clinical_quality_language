library Issue1871 version '1'

define function ToDecimalInterval(i Interval<Integer>): convert i to Interval<Decimal>

define NullIntegerInterval: null as Interval<Integer>

define "Null Literal Converted": convert (null as Interval<Integer>) to Interval<Decimal>

define "Null Operand Converted": ToDecimalInterval(null)

define "Non-null Operand Converted": ToDecimalInterval(Interval[1, 5))

define "Null Else Literal": if false then Interval[1.0, 2.0] else null as Interval<Integer>

define "Null Else Reference": if false then Interval[1.0, 2.0] else NullIntegerInterval
