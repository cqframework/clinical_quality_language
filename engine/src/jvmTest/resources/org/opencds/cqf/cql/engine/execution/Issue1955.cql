library Issue1955 version '1'

define "Or Less Before Day, Later Same Day": @2000-01-01T23:00:00.0 1 year or less before day of @2000-01-01T01:00:00.0
define "Or Less Before Day, Earlier Same Day": @2000-01-01T00:30:00.0 1 year or less before day of @2000-01-01T01:00:00.0
define "Or Less Before Day, Day Before": @1999-12-31T23:00:00.0 1 year or less before day of @2000-01-01T01:00:00.0
define "Or Less Before Day, Offset Day": @1999-01-01T05:00:00.0 1 year or less before day of @2000-01-01T01:00:00.0
define "Less Than Before Day, Offset Day": @1999-01-01T05:00:00.0 less than 1 year before day of @2000-01-01T01:00:00.0
define "Less Than On Or Before Day, Same Day": @2000-01-01T23:00:00.0 less than 1 year on or before day of @2000-01-01T01:00:00.0

define "Or Less After Day, Earlier Same Day": @2000-01-01T00:30:00.0 1 year or less after day of @2000-01-01T01:00:00.0
define "Or Less After Day, Day After": @2000-01-02T00:30:00.0 1 year or less after day of @2000-01-01T01:00:00.0
define "Or Less After Day, Offset Day": @2001-01-01T00:30:00.0 1 year or less after day of @2000-01-01T01:00:00.0
define "Less Than After Day, Offset Day": @2001-01-01T00:30:00.0 less than 1 year after day of @2000-01-01T01:00:00.0

define "Date Or Less Before Month, Same Month": @2000-01-15 1 year or less before month of @2000-01-20

define "Interval Ends Or Less Before Day, Same Day":
  Interval[@2000-01-01T22:00:00.0, @2000-01-01T23:00:00.0] ends 1 year or less before day of Interval[@2000-01-01T01:00:00.0, @2000-01-01T02:00:00.0]
