package org.opencds.cqf.cql.engine.fhir.converter

import org.cqframework.cql.shared.BigDecimal
import org.opencds.cqf.cql.engine.runtime.BaseTemporal
import org.opencds.cqf.cql.engine.runtime.Boolean
import org.opencds.cqf.cql.engine.runtime.Code
import org.opencds.cqf.cql.engine.runtime.Concept
import org.opencds.cqf.cql.engine.runtime.DateTime
import org.opencds.cqf.cql.engine.runtime.Decimal
import org.opencds.cqf.cql.engine.runtime.Integer
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.List
import org.opencds.cqf.cql.engine.runtime.Long
import org.opencds.cqf.cql.engine.runtime.Quantity
import org.opencds.cqf.cql.engine.runtime.Ratio
import org.opencds.cqf.cql.engine.runtime.String
import org.opencds.cqf.cql.engine.runtime.Time
import org.opencds.cqf.cql.engine.runtime.Tuple
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.util.Date
import org.opencds.cqf.fhir.instance.model.api.IBase
import org.opencds.cqf.fhir.instance.model.api.IBaseCoding
import org.opencds.cqf.fhir.instance.model.api.IBaseDatatype
import org.opencds.cqf.fhir.instance.model.api.IBaseOperationOutcome
import org.opencds.cqf.fhir.instance.model.api.IBaseParameters
import org.opencds.cqf.fhir.instance.model.api.ICompositeType
import org.opencds.cqf.fhir.instance.model.api.IIdType
import org.opencds.cqf.fhir.instance.model.api.IPrimitiveType

/**
 * Provides functions for converting from CQL-to-FHIR and vice versa. The return types on the
 * functions represent the most derived common type or interface across all FHIR versions. The
 * implementations of this interface are expected to return the appropriate version specific
 * structure for a given conversion (e.g. the interface for toFhirBoolean is defined as
 * IPrimitiveType&lt;Boolean&gt; but it will return n dstu3.model.BooleanType or
 * r4.model.BooleanType and so on).
 */
interface FhirTypeConverter {
    // CQL-to-FHIR conversions
    /**
     * Tests if an Object is a FHIR structure
     *
     * @param value the value to test
     * @return true if value is a FHIR structure, false otherwise
     * @throws NullPointerException if value is null
     */
    fun isFhirType(value: Any): kotlin.Boolean

    /**
     * Converts an Object to a FHIR structure.
     *
     * A Range or Period, and in R4 the string for a Long, carries the cqf-cqlType extension giving
     * its CQL type. That is deprecated and will be removed: the extension may only appear on the
     * Parameters.parameter or part that holds the value, not on the value itself. To keep the type,
     * use [toFhirParameters] or [addFhirParameter], which put it on the parameter.
     *
     * @param value the value to convert
     * @return a FHIR structure
     * @throws IllegalArgumentException is value is an Iterable
     */
    fun toFhirType(value: Value?): IBase?

    /**
     * Converts an iterable of Objects to FHIR structures. Preserves ordering, nulls, and sublist
     * hierarchy
     *
     * @param values an Iterable containing CQL structures, nulls, or sublists
     * @return n List containing FHIR types, nulls, and sublists
     */
    fun toFhirTypes(values: List): MutableList<Any?>?

    /**
     * Converts an Object to the equivalent CQL representation. This is used for arbitrary types
     * that do not have well-defined FHIR mappings, such as CQL Integer Intervals.
     *
     * The default implementation should use the CQL ToString operator and embed add the cqf-cqlText
     * extension to the FHIR structure.
     *
     * @param value the value to convert
     * @return a FHIR String
     * @return
     */
    fun toCqlText(value: Value?): IBaseDatatype?

    /**
     * Converts an Exception to a FHIR OperationOutcome.
     *
     * The default implementation should create an OperationOutcome with an issue of type
     * "exception" and severity "error", and include the exception message and stack trace in the
     * details.
     *
     * @param exception
     * @return a FHIR OperationOutcome
     */
    fun toFhirOperationOutcome(exception: Exception?): IBaseOperationOutcome?

    /**
     * Converts a String to a FHIR Id
     *
     * @param value the value to convert
     * @return a FHIR Id
     */
    fun toFhirId(value: String?): IIdType?

    /**
     * Converts a Boolean to a FHIR Boolean
     *
     * @param value the value to convert
     * @return a FHIR Boolean
     */
    fun toFhirBoolean(value: Boolean?): IPrimitiveType<kotlin.Boolean>?

    /**
     * Converts an Integer to a FHIR Integer
     *
     * @param value the value to convert
     * @return a FHIR Integer
     */
    fun toFhirInteger(value: Integer?): IPrimitiveType<Int>?

    /**
     * Converts a Long to a FHIR Integer64
     *
     * @param value the value to convert
     * @return a FHIR Integer64
     */
    fun toFhirInteger64(value: Long?): IPrimitiveType<kotlin.Long>?

    /**
     * Converts a BigDecimal to a FHIR Decimal
     *
     * @param value the value to convert
     * @return a FHIR Decimal
     */
    fun toFhirDecimal(value: Decimal?): IPrimitiveType<BigDecimal>?

    /**
     * Converts a CQL Date to a FHIR Date
     *
     * @param value the value to convert
     * @return a FHIR Date
     */
    fun toFhirDate(value: org.opencds.cqf.cql.engine.runtime.Date?): IPrimitiveType<Date>?

    /**
     * Converts a CQL DateTime to a FHIR DateTime
     *
     * @param value the value to convert
     * @return a FHIR DateTime
     */
    fun toFhirDateTime(value: DateTime?): IPrimitiveType<Date>?

    /**
     * Converts a CQL Time to a FHIR Time
     *
     * @param value the value to convert
     * @return a FHIR Time
     */
    fun toFhirTime(value: Time?): IPrimitiveType<kotlin.String>?

    /**
     * Converts a String to a FHIR String
     *
     * @param value the value to convert
     * @return a FHIR String
     */
    fun toFhirString(value: String?): IPrimitiveType<kotlin.String>?

    /**
     * Converts a CQL Quantity to a FHIR Quantity
     *
     * @param value the value to convert
     * @return a FHIR Quantity
     */
    fun toFhirQuantity(value: Quantity?): ICompositeType?

    /**
     * Determines whether the given string is a CQL calendar unit
     *
     * @param unit
     * @return true if the given unit is a CQL calendar unit
     */
    fun isCqlCalendarUnit(unit: kotlin.String?): kotlin.Boolean

    /**
     * Converts the given CQL unit to a UCUM definite-time duration unit according to the table and
     * process defined in the CQL specification: https://cql.hl7.org/02-authorsguide.html#quantities
     *
     * @param unit
     * @return An equivalent UCUM unit for the given CQL calendar duration unit, if the input is a
     *   CQL calendar duration unit, otherwise returns the input unit.
     */
    fun toUcumUnit(unit: kotlin.String?): kotlin.String?

    /**
     * Converts an Ucum unit to the equivalent CQL unit according to the table defined in the CQL
     * specification: https://cql.hl7.org/02-authorsguide.html#quantities
     *
     * @param unit
     * @return A CQL calendar unit if the input unit is an Ucum definite-duration unit, otherwise,
     *   the input unit
     */
    fun toCqlCalendarUnit(unit: kotlin.String?): kotlin.String?

    /**
     * Converts a CQL Ratio to a FHIR Ratio
     *
     * @param value the value to convert
     * @return a FHIR Ratio
     */
    fun toFhirRatio(value: Ratio?): ICompositeType?

    /**
     * Converts a CQL Code to a FHIR Coding
     *
     * @param value the value to convert
     * @return a FHIR Coding
     */
    fun toFhirCoding(value: Code?): IBaseCoding?

    /**
     * Converts a CQL Concept to a FHIR CodeableConcept
     *
     * @param value the value to convert
     * @return a FHIR CodeableConcept
     */
    fun toFhirCodeableConcept(value: Concept?): ICompositeType?

    /**
     * Converts a CQL Interval to a FHIR Period, with the deprecated cqf-cqlType described in
     * [toFhirType].
     *
     * @param value a Date, DateTime or Time Interval
     * @return a FHIR Period
     */
    fun toFhirPeriod(value: Interval?): ICompositeType?

    /**
     * Converts a CQL Interval to a FHIR Range, with the deprecated cqf-cqlType described in
     * [toFhirType] for an Interval of Integer, Long or Decimal.
     *
     * @param value a Quantity, Integer, Long or Decimal Interval
     * @return a FHIR Range
     */
    fun toFhirRange(value: Interval?): ICompositeType?

    /**
     * Converts a CQL Interval to FHIR Range or Period, with the deprecated cqf-cqlType described in
     * [toFhirType].
     *
     * @param value a Quantity, Integer, Long, Decimal, Date, or DateTime interval
     * @return A FHIR Range or Period
     */
    fun toFhirInterval(value: Interval?): IBase?

    /**
     * Converts a CQL Tuple to a FHIR Parameters.parameter with no name, whose parts are the Tuple's
     * elements, each with cqf-cqlType giving its CQL type.
     *
     * @param value the value to convert
     * @return a FHIR Parameters.parameter
     */
    fun toFhirTuple(value: Tuple?): IBase?

    /**
     * Converts named CQL values, such as the results of evaluating a library, to a FHIR Parameters
     * resource with a parameter for each value (see [addFhirParameter]).
     *
     * @param values the values, by name
     * @return a FHIR Parameters resource
     */
    fun toFhirParameters(values: Map<kotlin.String, Value?>): IBaseParameters

    /**
     * Adds a named CQL value to a FHIR Parameters resource.
     *
     * This follows Using CQL with FHIR (Conformance Requirements 4.3 and 4.4). The value is a
     * parameter with the given name, or one for each element of a non-empty List, and the
     * cqf-cqlType extension on each parameter gives the value's CQL type, as a CQL type specifier.
     * cqf-cqlType may only appear on a parameter, a part or a ParameterDefinition, not on the FHIR
     * value itself.
     * - A Tuple is a parameter whose parts are its elements, each with its own cqf-cqlType.
     * - A List within a List is a parameter whose parts, named `element`, are its elements.
     * - A null is a boolean with no value and a data-absent-reason.
     * - An empty List is a single entry where its elements would be, a boolean with no value and
     *   cqf-isEmptyList: `{ }` is one parameter with it, and `{ { } }` one parameter with one
     *   `element` part with it.
     * - An empty Tuple is a boolean with no value and cqf-isEmptyTuple, of type `Tuple { }`.
     * - Other values are the FHIR values [toFhirType] gives, without its deprecated cqf-cqlType.
     *
     * @param parameters the Parameters resource to add to
     * @param name the name of the parameter
     * @param value the value
     * @param cqlType the CQL type specifier of the value, such as the declared type of the
     *   expression that gave it, or null to use the type of the value (see [toCqlTypeSpecifier]),
     *   or `System.Any` for a null
     */
    fun addFhirParameter(
        parameters: IBaseParameters,
        name: kotlin.String,
        value: Value?,
        cqlType: kotlin.String?,
    )

    /**
     * Converts the parameters of a FHIR Parameters resource to CQL values, by name, reading each
     * value as the CQL type its parameter's cqf-cqlType gives. Parameters that share a name, or
     * have a List type, are a List, and the `element` parts of a parameter whose type is a List of
     * Lists are an inner List. This reads what [toFhirParameters] writes.
     *
     * @param parameters the Parameters resource
     * @return the values, by name, in the order of the parameters
     */
    fun toCqlParameters(parameters: IBaseParameters): Map<kotlin.String, Value?>

    /**
     * The CQL type specifier of a value, as cqf-cqlType gives it, such as `System.Integer`,
     * `Interval<System.Date>`, `List<System.String>` or `Tuple { id System.String, value
     * System.Decimal }`, as far as the runtime value tells it. A Tuple type specifier has no
     * colons.
     *
     * @param value the value
     * @return the type specifier, or null for a null
     */
    fun toCqlTypeSpecifier(value: Value?): kotlin.String?

    // FHIR-to-CQL conversions
    /**
     * Tests if an Object is a CQL type
     *
     * @param value the value to convert
     * @return true if value is a CQL type, false otherwise
     * @throws NullPointerException if value is null
     */
    fun isCqlType(value: Any): kotlin.Boolean

    /**
     * Converts an Object to a CQL type.
     *
     * @param value the value to convert a FHIR structure
     * @return a CQL type
     * @throws IllegalArgumentException is value is an Iterable
     */
    fun toCqlType(value: Any?): Any?

    /**
     * Converts an iterable of Objects to CQL types. Preserves ordering, nulls, and sublist
     * hierarchy
     *
     * @param values the values to convert an Iterable containing FHIR structures, nulls, or
     *   sublists
     * @return an Iterable containing CQL types, nulls, and sublists
     */
    fun toCqlTypes(values: Iterable<*>): Iterable<Any?>?

    /**
     * Converts a FHIR Id to a CQL String
     *
     * @param value the value to convert
     * @return a String
     */
    fun toCqlId(value: IIdType?): String?

    /**
     * Converts a FHIR Boolean to a CQL Boolean
     *
     * @param value the value to convert
     * @return a Boolean
     */
    fun toCqlBoolean(value: IPrimitiveType<kotlin.Boolean>?): Boolean?

    /**
     * Converts a FHIR Integer to a CQL Integer
     *
     * @param value the value to convert
     * @return an Integer
     */
    fun toCqlInteger(value: IPrimitiveType<Int>?): Integer?

    /**
     * Converts a FHIR Integer64 to a CQL Long
     *
     * @param value the value to convert
     * @return a Long
     */
    fun toCqlLong(value: IPrimitiveType<kotlin.Long>?): Long?

    /**
     * Converts a FHIR Decimal to a CQL Decimal
     *
     * @param value the value to convert
     * @return a BigDecimal
     */
    fun toCqlDecimal(value: IPrimitiveType<BigDecimal>?): Decimal?

    /**
     * Converts a FHIR Date to a CQL Date
     *
     * @param value the value to convert
     * @return a CQL Date
     * @throws IllegalArgumentException if value is not a Date
     */
    fun toCqlDate(value: IPrimitiveType<Date>?): org.opencds.cqf.cql.engine.runtime.Date?

    /**
     * Converts a FHIR DateTime to a CQL DateTime
     *
     * @param value the value to convert
     * @return a CQL DateTime
     * @throws IllegalArgumentException if value is not a DateTime
     */
    fun toCqlDateTime(value: IPrimitiveType<Date>?): DateTime?

    /**
     * Converts a FHIR DateTime, Date, or Instance to a CQL BaseTemporal
     *
     * @param value the value to convert
     * @return a CQL BaseTemporal
     * @throws IllegalArgumentException if value is not a DateTime, Date, or Instant
     */
    fun toCqlTemporal(value: IPrimitiveType<Date>?): BaseTemporal?

    /**
     * Converts a FHIR Time to a CQL Time
     *
     * @param value the value to convert
     * @return a CQL Time
     * @throws IllegalArgumentException if value is not a Time
     */
    fun toCqlTime(value: IPrimitiveType<kotlin.String>?): Time?

    /**
     * Converts a FHIR String to a CQL String
     *
     * @param value the value to convert
     * @return a String
     */
    fun toCqlString(value: IPrimitiveType<kotlin.String>?): String?

    /**
     * Converts a FHIR Quantity to a CQL Quantity
     *
     * @param value the value to convert
     * @return a CQL Quantity
     * @throws IllegalArgumentException if value is not a Quantity
     */
    fun toCqlQuantity(value: ICompositeType?): Quantity?

    /**
     * Converts a FHIR Ratio to a CQL Ratio
     *
     * @param value the value to convert
     * @return a CQL Ratio
     * @throws IllegalArgumentException if value is not a Ratio
     */
    fun toCqlRatio(value: ICompositeType?): Ratio?

    /**
     * Converts a FHIR Any to a CQL Any
     *
     * @param value the value to convert
     * @return a CQL Any
     */
    fun toCqlAny(value: IBase?): Any?

    /**
     * Converts a FHIR Coding to a CQL Code
     *
     * @param value the value to convert
     * @return a CQL Code
     */
    fun toCqlCode(value: IBaseCoding?): Code?

    /**
     * Converts a FHIR CodeableConcept to a CQL Concept
     *
     * @param value the value to convert
     * @return a CQL Concept
     * @throws IllegalArgumentException if value is not a CodeableConcept
     */
    fun toCqlConcept(value: ICompositeType?): Concept?

    /**
     * Converts a FHIR Range or Period to a CQL Interval
     *
     * @param value the value to convert
     * @return a CQL Interval
     * @throws IllegalArgumentException if value is not a Range or Period
     */
    fun toCqlInterval(value: ICompositeType?): Interval?

    /**
     * Converts a FHIR Structure to a CQL Tuple
     *
     * @param value the value to convert
     * @return a CQL Tuple
     */
    fun toCqlTuple(value: IBase?): Tuple?

    companion object {
        const val EMPTY_LIST_EXT_URL = "http://hl7.org/fhir/StructureDefinition/cqf-isEmptyList"
        const val EMPTY_TUPLE_EXT_URL = "http://hl7.org/fhir/StructureDefinition/cqf-isEmptyTuple"
        const val EMPTY_STRING_EXT_URL = "http://hl7.org/fhir/StructureDefinition/cqf-isEmptyString"
        const val DATA_ABSENT_REASON_EXT_URL =
            "http://hl7.org/fhir/StructureDefinition/data-absent-reason"
        const val DATA_ABSENT_REASON_UNKNOWN_CODE = "unknown"
        const val CQL_TYPE_EXT_URL = "http://hl7.org/fhir/StructureDefinition/cqf-cqlType"
        const val QUANTITY_PRECISION_EXT_URL =
            "http://hl7.org/fhir/StructureDefinition/quantity-precision"

        // Stacktrace of an exception that occurred during CQL evaluation, as the native platform
        // represents it (e.g. Java)
        const val NATIVE_STACK_TRACE_EXT_URL =
            "http://hl7.org/fhir/StructureDefinition/cqf-nativeStackTrace"

        // The CQL representation of a FHIR structure.
        const val CQL_TEXT_EXT_URL = "http://hl7.org/fhir/StructureDefinition/cqf-cqlText"

        // The actual precision of a dateTime, time or instant value that is less precise than
        // its value shows (for example a CQL DateTime at hour precision, zero-filled to seconds).
        const val TIME_PRECISION_EXT_URL = "http://hl7.org/fhir/StructureDefinition/time-precision"
    }
}
