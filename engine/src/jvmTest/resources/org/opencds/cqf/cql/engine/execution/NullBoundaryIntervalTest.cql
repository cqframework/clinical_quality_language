library NullBoundaryIntervalTest version '1'

define "Closed Integer": Interval[null as Integer, null as Integer]

define "Half Open Integer": Interval[null as Integer, null as Integer)

define "Open Integer": Interval(null as Integer, null as Integer)

define "Closed DateTime": Interval[null as DateTime, null as DateTime]

define "Untyped": Interval[null, null]

define "Closed Integer Is Interval Of Integer": "Closed Integer" is Interval<Integer>

define "Closed Integer Is Interval Of Decimal": "Closed Integer" is Interval<Decimal>

define "Values": { 1, 2 }

define "Missing Data": Interval[First(Values X where X > 5), First(Values X where X > 5)]
