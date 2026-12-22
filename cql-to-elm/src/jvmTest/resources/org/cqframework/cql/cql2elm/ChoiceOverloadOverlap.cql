library ChoiceOverloadOverlap

// Overlap: the choice takes Integer, which the first overload also takes (#1336)
define function Foo(t Integer): 'integer'
define function Foo(t Choice<Integer, Decimal>): 'choice'

// Overlap, with the choice defined first, on the second of two parameters
define function Bar(s String, t Choice<Integer, Decimal>): 'choice'
define function Bar(s String, t Decimal): 'decimal'

// Overlap between choices: the second's types are some of the first's
define function Baz(t Choice<Integer, Decimal, String>): 'three'
define function Baz(t Choice<Integer, Decimal>): 'two'

// No overlap: the types are disjoint
define function Qux(t Integer): 'integer'
define function Qux(t Choice<Decimal, String>): 'choice'

// No overlap: a different number of parameters
define function Quux(t Integer): 'one'
define function Quux(t Choice<Integer, Decimal>, u Integer): 'two'

// No overlap: neither includes the other
define function Corge(s String, t Choice<Integer, Decimal>): 'first'
define function Corge(s Choice<String, Boolean>, t Integer): 'second'

define FooOfInteger: Foo(5)
