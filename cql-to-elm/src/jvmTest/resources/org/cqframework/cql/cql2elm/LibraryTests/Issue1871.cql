library Issue1871

define function ToDecimalInterval(i Interval<Integer>): convert i to Interval<Decimal>

define NullLiteralConverted: convert (null as Interval<Integer>) to Interval<Decimal>

define NullElse: if false then Interval[1.0, 2.0] else null as Interval<Integer>

define BranchesConverted: convert (if true then Interval[1, 2] else null as Interval<Integer>) to Interval<Decimal>
