library Issue1871

define function ToDecimalInterval(i Interval<Integer>): convert i to Interval<Decimal>

define NullLiteralConverted: convert (null as Interval<Integer>) to Interval<Decimal>

define NullElse: if false then Interval[1.0, 2.0] else null as Interval<Integer>

define BranchesConverted: convert (if true then Interval[1, 2] else null as Interval<Integer>) to Interval<Decimal>

define CaseConverted: convert (case when true then Interval[1, 2] when false then null as Interval<Integer> else null end) to Interval<Decimal>

define DateBranchConverted: Interval[@2020-01-01T, @2021-01-01T] includes (if true then Interval[@2020-02-01, @2020-03-01] else null)

define PointBranchConverted: (if true then Interval[1, 2] else null as Interval<Integer>) contains 1.5
