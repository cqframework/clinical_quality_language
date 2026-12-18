package org.cqframework.cql.modelinfo.fhir

import org.hl7.elm_modelinfo.r1.ChoiceTypeSpecifier
import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.elm_modelinfo.r1.NamedTypeSpecifier

/**
 * Builds FHIRHelpers for a FHIR model built from a core package, so that each version of FHIR has
 * the library its model's conversions call.
 *
 * Most of FHIRHelpers is the same for every version, and is written here as the Using CQL IG
 * publishes it: the conversions of Period, Quantity, Ratio, Range, Coding and CodeableConcept, and
 * the FHIRPath functions the engine provides. The rest follows from the model:
 * - `ToValue` takes the types an extension's value can have, and converts each as the model does;
 * - `ToString` for each enum class;
 * - a conversion and a `getValue` for each primitive the model converts. Those for `dateTime`,
 *   `instant`, `decimal` and `time` honor the precision extensions.
 *
 * The library's version is the model's.
 */
class FhirHelpersBuilder(private val model: ModelInfo) {
    val libraryName: String = "FHIRHelpers"

    private val classes: Map<String, ClassInfo> =
        model.typeInfo.filterIsInstance<ClassInfo>().associateBy { it.name!! }

    /** The CQL type of each primitive's value: `boolean` to `Boolean`. */
    private val primitiveValues: Map<String, String> =
        classes.values
            .filter { it.identifier != null }
            .mapNotNull { c ->
                val value = c.element.firstOrNull { it.name == VALUE }?.elementType
                value?.takeIf { it.startsWith(SYSTEM) }?.let { c.name!! to it.removePrefix(SYSTEM) }
            }
            .toMap()

    /** The primitives the model converts, with the FHIRHelpers function for each. */
    private val primitiveConversions: Map<String, String> =
        model.conversionInfo
            .mapNotNull { c ->
                val from = c.fromType!!.removePrefix("${model.name}.")
                if (from in primitiveValues) from to c.functionName!!.substringAfter('.') else null
            }
            .toMap()

    fun build(): String {
        val version = model.version!!
        return buildString {
            appendLine(HEAD_COMMENT)
            appendLine("library $libraryName version '$version'")
            appendLine()
            appendLine("using ${model.name} version '$version'")
            appendLine()
            appendLine(HEAD)
            appendLine(toValue())
            appendLine()
            appendLine(EXTERNALS)
            appendLine()
            enumClasses().forEach { appendLine("define function ToString(value $it): value.value") }
            primitiveConversions.keys.sorted().forEach { appendLine(conversion(it)) }
            appendLine()
            appendLine(GET_VALUE_COMMENT)
            primitiveConversions.keys.sorted().forEach { type ->
                val body = PRECISION_FUNCTIONS[type]?.let { "$it(primitive)" } ?: "primitive.value"
                appendLine(
                    "define function getValue(primitive $type) returns " +
                        "${primitiveValues.getValue(type)}: $body"
                )
            }
        }
    }

    /** The enum classes: those with a value but no definition of their own. */
    private fun enumClasses(): List<String> =
        classes.values
            .filter { c ->
                c.identifier == null && '.' !in c.name!! && c.element.singleOrNull()?.name == VALUE
            }
            .map { it.name!! }
            .sorted()

    private fun conversion(type: String): String =
        PRECISION_TEMPLATES[type]
            ?: "define function ${primitiveConversions.getValue(type)}(value $type): value.value"

    /**
     * `ToValue` over the types an extension's value can have: a primitive gives its value, a type
     * the model converts (or one derived from it, such as Age from Quantity) its conversion, and
     * any other type is returned as it is.
     */
    private fun toValue(): String {
        val choices =
            (classes.getValue("Extension").element.single { it.name == VALUE }.elementTypeSpecifier
                    as ChoiceTypeSpecifier)
                .choice
                .map { (it as NamedTypeSpecifier).name!! }
        val cases = ArrayList<String>()
        val unconverted = ArrayList<String>()
        for (type in choices.filter { it in primitiveValues }) {
            val body = PRECISION_FUNCTIONS[type]?.let { "$it(value as $type)" }
            cases += "      when value is $type then ${body ?: "(value as $type).value"}"
        }
        for (type in choices.filter { it !in primitiveValues }) {
            val function = complexConversion(type)
            if (function == null) unconverted += type
            else cases += "      when value is $type then $function(value as $type)"
        }
        return buildString {
            append("define function ToValue(value ")
            append(choices.joinToString(",\n        ", "Choice<", ">"))
            appendLine("):")
            appendLine("    case")
            cases.forEach { appendLine(it) }
            if (unconverted.isEmpty()) appendLine("      else null")
            else {
                append("      else value as ")
                appendLine(unconverted.joinToString(",\n        ", "Choice<", ">"))
            }
            append("    end")
        }
    }

    /** The conversion for [type] or the nearest class it derives from: `ToQuantity` for `Age`. */
    private fun complexConversion(type: String): String? =
        generateSequence(classes[type]) { c ->
                c.baseType?.removePrefix("${model.name}.")?.let { classes[it] }
            }
            .firstNotNullOfOrNull { COMPLEX_CONVERSIONS[it.name] }

    companion object {
        private const val VALUE = "value"
        private const val SYSTEM = "System."

        private val COMPLEX_CONVERSIONS =
            mapOf(
                "Quantity" to "ToQuantity",
                "CodeableConcept" to "ToConcept",
                "Coding" to "ToCode",
                "Range" to "ToInterval",
                "Period" to "ToInterval",
                "Ratio" to "ToRatio",
            )

        /** The primitives whose conversion honors a precision extension. */
        private val PRECISION_FUNCTIONS =
            mapOf(
                "dateTime" to "ToDateTime",
                "instant" to "ToDateTime",
                "decimal" to "ToDecimal",
                "time" to "ToTime",
            )

        private val PRECISION_TEMPLATES =
            mapOf(
                "dateTime" to PRECISION_DATETIME,
                "instant" to PRECISION_INSTANT,
                "decimal" to PRECISION_DECIMAL,
                "time" to PRECISION_TIME,
            )
    }
}

// The parts of FHIRHelpers that are the same for every version of FHIR, as the Using CQL IG
// publishes them (FHIRHelpers 4.0.2, in its 3.0.0 CI build).

private val HEAD_COMMENT: String =
    """
/*
@author: Bryn Rhodes
@description: This library defines functions to convert between FHIR
 data types and CQL system-defined types, as well as functions to support
 FHIRPath implementation. For more information, see the FHIRHelpers wiki page:
 https://github.com/cqframework/clinical_quality_language/wiki/FHIRHelpers
@allowFluent: true
*/
"""
        .removePrefix("\n")
        .removeSuffix("\n")

private val HEAD: String =
    """
/*
@description: Converts the given [Period](https://hl7.org/fhir/datatypes.html#Period)
value to a CQL DateTime Interval
@comment: If the start value of the given period is unspecified, the starting
boundary of the resulting interval will be open (meaning the start of the interval
is unknown, as opposed to interpreted as the beginning of time).
*/
define function ToInterval(period FHIR.Period):
    if period is null then
        null
    else
        if period."start" is null then
            Interval(ToDateTime(period."start"), ToDateTime(period."end")]
        else
            Interval[ToDateTime(period."start"), ToDateTime(period."end")]

/*
@description: Converts a UCUM definite duration unit to a CQL calendar duration
unit using conversions specified in the [quantities](https://cql.hl7.org/02-authorsguide.html#quantities)
topic of the CQL specification.
@comment: Note that for durations above days (or weeks), the conversion is understood to be approximate
*/
define function ToCalendarUnit(unit System.String):
    case unit
        when 'ms' then 'millisecond'
        when 's' then 'second'
        when 'min' then 'minute'
        when 'h' then 'hour'
        when 'd' then 'day'
        when 'wk' then 'week'
        when 'mo' then 'month'
        when 'a' then 'year'
        else unit
    end

/*
@description: Converts the given FHIR [Quantity](https://hl7.org/fhir/datatypes.html#Quantity)
value to a CQL Quantity
@comment: If the given quantity has a comparator specified, a runtime error is raised. If the given quantity
has a system other than UCUM (i.e. `http://unitsofmeasure.org`) or CQL calendar units (i.e. `http://hl7.org/fhirpath/CodeSystem/calendar-units`)
an error is raised. For UCUM to calendar units, the `ToCalendarUnit` function is used.
@seealso: ToCalendarUnit
*/
define function ToQuantity(quantity FHIR.Quantity):
    case
        when quantity is null then null
        when quantity.value is null then null
        when quantity.comparator is not null then
            Message(null, true, 'FHIRHelpers.ToQuantity.ComparatorQuantityNotSupported', 'Error', 'FHIR Quantity value has a comparator and cannot be converted to a System.Quantity value.')
        when quantity.system is null or quantity.system.value = 'http://unitsofmeasure.org'
              or quantity.system.value = 'http://hl7.org/fhirpath/CodeSystem/calendar-units' then
            System.Quantity { value: ToDecimal(quantity.value), unit: ToCalendarUnit(Coalesce(quantity.code.value, quantity.unit.value, '1')) }
        else
            Message(null, true, 'FHIRHelpers.ToQuantity.InvalidFHIRQuantity', 'Error', 'Invalid FHIR Quantity code: ' & quantity.unit.value & ' (' & quantity.system.value & '|' & quantity.code.value & ')')
    end

/*
@description: Converts the given FHIR [Quantity](https://hl7.org/fhir/datatypes.html#Quantity) value to a CQL Quantity, ignoring
the comparator element. This function should only be used when an application is justified in ignoring the comparator value (i.e. the
context is looking for boundary).
@comment: If the given quantity has a system other than UCUM (i.e. `http://unitsofmeasure.org`) or CQL calendar units
(i.e. `http://hl7.org/fhirpath/CodeSystem/calendar-units`) an error is raised. For UCUM to calendar units, the `ToCalendarUnit` function
is used.
@seealso: ToCalendarUnit
*/
define function ToQuantityIgnoringComparator(quantity FHIR.Quantity):
    case
        when quantity is null then null
        when quantity.value is null then null
        when quantity.system is null or quantity.system.value = 'http://unitsofmeasure.org'
              or quantity.system.value = 'http://hl7.org/fhirpath/CodeSystem/calendar-units' then
            System.Quantity { value: ToDecimal(quantity.value), unit: ToCalendarUnit(Coalesce(quantity.code.value, quantity.unit.value, '1')) }
        else
            Message(null, true, 'FHIRHelpers.ToQuantity.InvalidFHIRQuantity', 'Error', 'Invalid FHIR Quantity code: ' & quantity.unit.value & ' (' & quantity.system.value & '|' & quantity.code.value & ')')
    end

/*
@description: Converts the given FHIR [Quantity](https://hl7.org/fhir/datatypes.html#Quantity) value to a CQL Interval of Quantity.
@comment: If the given quantity has a comparator, it is used to construct an interval based on the value of the comparator. If the comparator
is less than, the resulting interval will start with a null closed boundary and end with an open boundary on the quantity. If the comparator
is less than or equal, the resulting interval will start with a null closed boundary and end with a closed boundary on the quantity. If the
comparator is greater than or equal, the resulting interval will start with a closed boundary on the quantity and end with a closed null boundary.
If the comparator is greater than, the resulting interval will start with an open boundary on the quantity and end with a closed null boundary.
If no comparator is specified, the resulting interval will start and end with a closed boundary on the quantity.
*/
define function ToInterval(quantity FHIR.Quantity):
    if quantity is null then null else
        case quantity.comparator.value
            when '<' then
                Interval[
                    null,
                    ToQuantityIgnoringComparator(quantity)
                )
            when '<=' then
                Interval[
                    null,
                    ToQuantityIgnoringComparator(quantity)
                ]
            when '>=' then
                Interval[
                    ToQuantityIgnoringComparator(quantity),
                    null
                ]
            when '>' then
                Interval(
                    ToQuantityIgnoringComparator(quantity),
                    null
                ]
            else
                Interval[ToQuantity(quantity), ToQuantity(quantity)]
        end

/*
@description: Converts the given FHIR [Ratio](https://hl7.org/fhir/datatypes.html#Ratio) value to a CQL Ratio.
*/
define function ToRatio(ratio FHIR.Ratio):
    if ratio is null then
        null
    else
        System.Ratio { numerator: ToQuantity(ratio.numerator), denominator: ToQuantity(ratio.denominator) }

/*
@description: Converts the given FHIR [Range](https://hl7.org/fhir/datatypes.html#Range) value to a CQL Interval of Quantity
*/
define function ToInterval(range FHIR.Range):
    if range is null then
        null
    else
        Interval[ToQuantity(range.low), ToQuantity(range.high)]

/*
@description: Converts the given FHIR [Coding](https://hl7.org/fhir/datatypes.html#Coding) value to a CQL Code.
*/
define function ToCode(coding FHIR.Coding):
    if coding is null then
        null
    else
        System.Code {
          code: coding.code.value,
          system: coding.system.value,
          version: coding.version.value,
          display: coding.display.value
        }

/*
@description: Converts the given FHIR [CodeableConcept](https://hl7.org/fhir/datatypes.html#CodeableConcept) value to a CQL Concept.
*/
define function ToConcept(concept FHIR.CodeableConcept):
    if concept is null then
        null
    else
        System.Concept {
            codes: concept.coding C return ToCode(C),
            display: concept.text.value
        }

/*
@description: Converts the given value (assumed to be a URI) to a CQL [ValueSet](https://cql.hl7.org/09-b-cqlreference.html#valueset)
*/
define function ToValueSet(uri String):
    if uri is null then
        null
    else
        System.ValueSet {
            id: uri
        }

/*
@description: Constructs a FHIR [Reference](https://hl7.org/fhir/datatypes.html#Reference) from the given reference (assumed to be a FHIR resource URL)
*/
define function reference(reference String):
    if reference is null then
        null
    else
        Reference { reference: string { value: reference } }

/*
@description: Converts the given value to a CQL value using the appropriate accessor or conversion function.
@comment: Primitive values are converted to the corresponding CQL value (using ToDateTime, ToDecimal, and ToTime for
dateTime, instant, decimal, and time values, so that the precision extensions are honored). Age, Count, Distance,
Duration, and Quantity values are converted with ToQuantity, CodeableConcept with ToConcept, Coding with ToCode, Range
and Period with ToInterval, and Ratio with ToRatio. Values of other complex types are returned unchanged.
*/
"""
        .removePrefix("\n")
        .removeSuffix("\n")

private val EXTERNALS: String =
    """
/*
@description: Resolve the given reference as a url to a resource. If the item resolves, the Resource is returned, otherwise the result is null.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function resolve(reference String) returns Resource: external
/*
@description: Resolve the reference element of the given Reference. If the item resolves, the Resource is returned, otherwise the result is null.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function resolve(reference Reference) returns Resource: external
/*
@description: Constructs a Reference to the given Resource. The resulting reference will typically be relative, but implementations may provide a base URL if one can be unambiguously determined.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function reference(resource Resource) returns Reference: external
/*
@description: Returns any extensions with the given url defined on the given element.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function extension(element Element, url String) returns List<Extension>: external
/*
@description: Returns any extensions with the given url defined on the given resource.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function extension(resource DomainResource, url String) returns List<Extension>: external
/*
@description: Returns any modifier extensions with the given url defined on the given element.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function modifierExtension(element BackboneElement, url String) returns List<Extension>: external
/*
@description: Returns any modifier extensions with the given url defined on the given resource.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function modifierExtension(resource DomainResource, url String) returns List<Extension>: external
/*
@description: Returns true if the element is a FHIR primitive type with a value element (as opposed to having only extensions); false otherwise
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function hasValue(element Element) returns Boolean: external
/*
@description: Returns the value of the FHIR primitive; null otherwise
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function getValue(element Element) returns Any: external
/*
@description: Returns a list containing only those elements in the input that are of the given type, specified as a string.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function ofType(identifier String) returns List<Any>: external
/*
@description: Returns true if the input is of the given type; false otherwise
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function is(identifier String) returns Boolean: external
/*
@description: If the input is of the given type; returns the value as that type; null otherwise.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function as(identifier String) returns Any: external
/*
@description: Returns the FHIR element definition for the given element
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function elementDefinition(element Element) returns ElementDefinition: external
/*
@description: Returns the given slice as defined in the given structure definition. The structure argument is a uri that resolves to the structure definition, and the name must be the name of a slice within that structure definition. If the structure cannot be resolved, or the name of the slice within the resolved structure is not present, an error is thrown.
@comment: For every element in the input collection, if the resolved slice is present on the element, it will be returned. If the slice does not match any element in the input collection, or if the input collection is empty, the result is an empty collection ({ }).
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function slice(element Element, url String, name String) returns List<Element>: external
/*
@description: For each element in the input collection, verifies that there are no modifying extensions defined other than the ones given by the modifier argument. If the check passes, the input collection is returned. Otherwise, an error is thrown.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function checkModifiers(resource Resource) returns Resource: external
/*
@description: For each element in the input collection, verifies that there are no modifying extensions defined other than the ones given by the modifier argument. If the check passes, the input collection is returned. Otherwise, an error is thrown.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function checkModifiers(resource Resource, modifier String) returns Resource: external
/*
@description: For each element in the input collection, verifies that there are no modifying extensions defined other than the ones given by the modifier argument. If the check passes, the input collection is returned. Otherwise, an error is thrown.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function checkModifiers(element Element) returns Element: external
/*
@description: For each element in the input collection, verifies that there are no modifying extensions defined other than the ones given by the modifier argument. If the check passes, the input collection is returned. Otherwise, an error is thrown.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function checkModifiers(element Element, modifier String) returns Element: external
/*
@description: Returns true if the single input element conforms to the profile specified by the structure argument, and false otherwise. If the structure cannot be resolved to a valid profile, an error is thrown. If the input contains more than one element, an error is thrown. If the input is empty, the result is empty.
@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function conformsTo(resource Resource, structure String) returns Boolean: external
/*
@description: Returns true if the given code is equal to a code in the valueset, so long as the valueset only contains one codesystem. If the valueset contains more than one codesystem, an error is thrown.
@comment: If the valueset cannot be resolved as a uri to a value set, an error is thrown.

Note that implementations are encouraged to make use of a terminology service to provide this functionality.

For example:

```fhirpath
Observation.component.where(code.memberOf('http://hl7.org/fhir/ValueSet/observation-vitalsignresult'))
```

This expression returns components that have a code that is a member of the observation-vitalsignresult valueset.

@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function memberOf(code code, valueSet String) returns Boolean: external
/*
@description: Returns true if the code is a member of the given valueset.
@comment: If the valueset cannot be resolved as a uri to a value set, an error is thrown.

Note that implementations are encouraged to make use of a terminology service to provide this functionality.

For example:

```fhirpath
Observation.component.where(code.memberOf('http://hl7.org/fhir/ValueSet/observation-vitalsignresult'))
```

This expression returns components that have a code that is a member of the observation-vitalsignresult valueset.

@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function memberOf(coding Coding, valueSet String) returns Boolean: external
/*
@description: Returns true if any code in the concept is a member of the given valueset.
@comment: If the valueset cannot be resolved as a uri to a value set, an error is thrown.

Note that implementations are encouraged to make use of a terminology service to provide this functionality.

For example:

```fhirpath
Observation.component.where(code.memberOf('http://hl7.org/fhir/ValueSet/observation-vitalsignresult'))
```

This expression returns components that have a code that is a member of the observation-vitalsignresult valueset.

@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function memberOf(concept CodeableConcept, valueSet String) returns Boolean: external
/*
@description: Returns true if the source code is equivalent to the given code, or if the source code subsumes the given code (i.e. the source code is an ancestor of the given code in a subsumption hierarchy), and false otherwise.

@comment: If the Codings are from different code systems, the relationships between the code systems must be well-defined or a run-time error is thrown.

Note that implementations are encouraged to make use of a terminology service to provide this functionality.

@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function subsumes(coding Coding, subsumedCoding Coding) returns Boolean: external
/*
@description: Returns true if any Coding in the source or given elements is equivalent to or subsumes the given code.

@comment: If the Codings are from different code systems, the relationships between the code systems must be well-defined or a run-time error is thrown.

Note that implementations are encouraged to make use of a terminology service to provide this functionality.

@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function subsumes(concept CodeableConcept, subsumedConcept CodeableConcept) returns Boolean: external
/*
@description: Returns true if the source code is equivalent to the given code, or if the source code is subsumed by the given code (i.e. the source code is a descendant of the given code in a subsumption hierarchy), and false otherwise.

@comment: If the Codings are from different code systems, the relationships between the code systems must be well-defined or a run-time error is thrown.

Note that implementations are encouraged to make use of a terminology service to provide this functionality.

@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function subsumedBy(coding Coding, subsumingCoding Coding) returns Boolean: external
/*
@description: Returns true if any Coding in the source or given elements is equivalent to or subsumed by the given code.

@comment: If the Codings are from different code systems, the relationships between the code systems must be well-defined or a run-time error is thrown.

Note that implementations are encouraged to make use of a terminology service to provide this functionality.

@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function subsumedBy(concept CodeableConcept, subsumingConcept CodeableConcept) returns Boolean: external
/*
@description: When invoked on an xhtml element, returns true if the rules around HTML usage are met, and false if they are not. The return value is undefined (null) on any other kind of element.

@seealso: https://hl7.org/fhir/fhirpath.html#functions
*/
define function htmlChecks(element Element) returns Boolean: external
"""
        .removePrefix("\n")
        .removeSuffix("\n")

private val PRECISION_DATETIME: String =
    """
/*
@description: Converts the given FHIR [dateTime](https://hl7.org/fhir/datatypes.html#dateTime) value to a CQL DateTime,
honoring the precision given by a [time-precision](https://hl7.org/fhir/extensions/StructureDefinition-time-precision.html)
extension on the value
@comment: If the value has a time-precision extension of `s`, `min`, `h`, `d`, `mo`, or `a`, the result is the value
truncated to that precision (for example, `2014-02-01T10:00:00Z` with a time-precision of `min` converts to
`@2014-02-01T10:00Z`). Without the extension, or with a precision of `ms`, the result is the value as given. Any
other precision (such as `wk`) is not a valid precision for a dateTime, and the result is null.
*/
define function ToDateTime(value dateTime):
  value V
    let p: (V.extension.where(url.value = 'http://hl7.org/fhir/StructureDefinition/time-precision').single().value as FHIR.code).value
    return
      case
        when p is null or p = 'ms' then V.value
        when p = 's' then DateTime(year from V.value, month from V.value, day from V.value, hour from V.value, minute from V.value, second from V.value, null, timezoneoffset from V.value)
        when p = 'min' then DateTime(year from V.value, month from V.value, day from V.value, hour from V.value, minute from V.value, null, null, timezoneoffset from V.value)
        when p = 'h' then DateTime(year from V.value, month from V.value, day from V.value, hour from V.value, null, null, null, timezoneoffset from V.value)
        when p = 'd' then DateTime(year from V.value, month from V.value, day from V.value, null, null, null, null, timezoneoffset from V.value)
        when p = 'mo' then DateTime(year from V.value, month from V.value, null, null, null, null, null, timezoneoffset from V.value)
        when p = 'a' then DateTime(year from V.value, null, null, null, null, null, null, timezoneoffset from V.value)
        else null
      end
"""
        .removePrefix("\n")
        .removeSuffix("\n")

private val PRECISION_DECIMAL: String =
    """
/*
@description: Converts the given FHIR [decimal](https://hl7.org/fhir/datatypes.html#decimal) value to a CQL Decimal,
honoring the precision given by a [quantity-precision](https://hl7.org/fhir/extensions/StructureDefinition-quantity-precision.html)
extension on the value
@comment: If the value has a quantity-precision extension, the result is the value rounded to that number of decimal
places (for example, `6.3` with a quantity-precision of `2` converts to `6.30`). Without the extension, the result is
the value as given.
*/
define function ToDecimal(value decimal):
  value V
    let p: (V.extension.where(url.value = 'http://hl7.org/fhir/StructureDefinition/quantity-precision').single().value as FHIR.integer).value
    return
      if p is null then V.value
      else Round(V.value, p)
"""
        .removePrefix("\n")
        .removeSuffix("\n")

private val PRECISION_INSTANT: String =
    """
/*
@description: Converts the given FHIR [instant](https://hl7.org/fhir/datatypes.html#instant) value to a CQL DateTime,
honoring the precision given by a [time-precision](https://hl7.org/fhir/extensions/StructureDefinition-time-precision.html)
extension on the value
@comment: The precision is applied as for a dateTime (see ToDateTime(dateTime)).
*/
define function ToDateTime(value instant):
  value V
    let p: (V.extension.where(url.value = 'http://hl7.org/fhir/StructureDefinition/time-precision').single().value as FHIR.code).value
    return
      case
        when p is null or p = 'ms' then V.value
        when p = 's' then DateTime(year from V.value, month from V.value, day from V.value, hour from V.value, minute from V.value, second from V.value, null, timezoneoffset from V.value)
        when p = 'min' then DateTime(year from V.value, month from V.value, day from V.value, hour from V.value, minute from V.value, null, null, timezoneoffset from V.value)
        when p = 'h' then DateTime(year from V.value, month from V.value, day from V.value, hour from V.value, null, null, null, timezoneoffset from V.value)
        when p = 'd' then DateTime(year from V.value, month from V.value, day from V.value, null, null, null, null, timezoneoffset from V.value)
        when p = 'mo' then DateTime(year from V.value, month from V.value, null, null, null, null, null, timezoneoffset from V.value)
        when p = 'a' then DateTime(year from V.value, null, null, null, null, null, null, timezoneoffset from V.value)
        else null
      end
"""
        .removePrefix("\n")
        .removeSuffix("\n")

private val PRECISION_TIME: String =
    """
/*
@description: Converts the given FHIR [time](https://hl7.org/fhir/datatypes.html#time) value to a CQL Time,
honoring the precision given by a [time-precision](https://hl7.org/fhir/extensions/StructureDefinition-time-precision.html)
extension on the value
@comment: If the value has a time-precision extension of `s`, `min`, or `h`, the result is the value truncated to that
precision (for example, `10:30:00` with a time-precision of `min` converts to `@T10:30`). Without the extension, or
with a precision of `ms`, the result is the value as given. Any other precision is not a valid precision for a
time, and the result is null.
*/
define function ToTime(value time):
  value V
    let p: (V.extension.where(url.value = 'http://hl7.org/fhir/StructureDefinition/time-precision').single().value as FHIR.code).value
    return
      case
        when p is null or p = 'ms' then V.value
        when p = 's' then Time(hour from V.value, minute from V.value, second from V.value, null)
        when p = 'min' then Time(hour from V.value, minute from V.value, null, null)
        when p = 'h' then Time(hour from V.value, null, null, null)
        else null
      end
"""
        .removePrefix("\n")
        .removeSuffix("\n")

private val GET_VALUE_COMMENT: String =
    """
// New getValue() functions to support FHIRPath-style value access
"""
        .removePrefix("\n")
        .removeSuffix("\n")
