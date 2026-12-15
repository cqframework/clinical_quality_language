// The expected FHIR values are JSON, which reads best on one line each
@file:Suppress("MaxLineLength")

package org.opencds.cqf.cql.engine.fhir.converter

import ca.uhn.fhir.context.BaseRuntimeElementCompositeDefinition
import ca.uhn.fhir.context.FhirContext
import ca.uhn.fhir.context.FhirVersionEnum
import ca.uhn.fhir.parser.StrictErrorHandler
import java.math.BigDecimal
import java.time.ZoneOffset
import java.util.stream.Stream
import org.cqframework.cql.cql2elm.CqlCompiler
import org.cqframework.cql.cql2elm.CqlCompilerException.ErrorSeverity
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.ModelManager
import org.hl7.fhir.instance.model.api.IBase
import org.hl7.fhir.instance.model.api.IBaseExtension
import org.hl7.fhir.instance.model.api.IBaseHasExtensions
import org.hl7.fhir.instance.model.api.IBaseParameters
import org.hl7.fhir.instance.model.api.IPrimitiveType
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.CQL_TYPE_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.DATA_ABSENT_REASON_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.EMPTY_LIST_EXT_URL
import org.opencds.cqf.cql.engine.fhir.converter.FhirTypeConverter.Companion.EMPTY_TUPLE_EXT_URL
import org.opencds.cqf.cql.engine.runtime.Code
import org.opencds.cqf.cql.engine.runtime.Concept
import org.opencds.cqf.cql.engine.runtime.Date
import org.opencds.cqf.cql.engine.runtime.DateTime
import org.opencds.cqf.cql.engine.runtime.Interval
import org.opencds.cqf.cql.engine.runtime.Quantity
import org.opencds.cqf.cql.engine.runtime.Ratio
import org.opencds.cqf.cql.engine.runtime.Time
import org.opencds.cqf.cql.engine.runtime.Tuple
import org.opencds.cqf.cql.engine.runtime.Value
import org.opencds.cqf.cql.engine.runtime.dateTypeName
import org.opencds.cqf.cql.engine.runtime.toCqlBoolean
import org.opencds.cqf.cql.engine.runtime.toCqlDecimal
import org.opencds.cqf.cql.engine.runtime.toCqlInteger
import org.opencds.cqf.cql.engine.runtime.toCqlList
import org.opencds.cqf.cql.engine.runtime.toCqlLong
import org.opencds.cqf.cql.engine.runtime.toCqlString

/**
 * CQL values of every type as FHIR Parameters, in every FHIR version the converters support.
 *
 * cqf-cqlType gives the CQL type of the value of a Parameters.parameter or
 * Parameters.parameter.part, and may only appear on those elements, not on the FHIR value itself.
 * So each parameter and part has the cqf-cqlType of its value, no FHIR value has one, and reading
 * the parameters back gives the same CQL values.
 */
internal class ParameterMappingTests {

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("cases")
    fun valueRoundTripsThroughParameters(version: FhirVersionEnum, case: Case) {
        val converter = FhirTypeConverterFactory().create(version)

        val parameters = converter.toFhirParameters(mapOf(NAME to case.value))
        val written = parametersOf(parameters)
        Assertions.assertEquals(case.count, written.size, "parameters written")
        for (parameter in written) {
            Assertions.assertEquals(case.cqlType, cqlTypeOf(parameter), "cqf-cqlType")
        }
        assertNoCqlTypeOnValues(version, written)

        Assertions.assertEquals(
            mapOf(NAME to case.value),
            converter.toCqlParameters(parameters),
            "FHIR to CQL",
        )
        val json = context(version).newJsonParser().encodeResourceToString(parameters)
        Assertions.assertEquals(
            mapOf(NAME to case.value),
            converter.toCqlParameters(parsed(version, json)),
            "FHIR JSON to CQL",
        )
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("versions")
    fun eachValueIsAParameter(version: FhirVersionEnum) {
        val converter = FhirTypeConverterFactory().create(version)
        val values =
            linkedMapOf(
                "a" to 1.toCqlInteger(),
                "b" to "x".toCqlString(),
                "c" to null,
                "d" to listOf(2.toCqlInteger(), 3.toCqlInteger()).toCqlList(),
            )

        val parameters = converter.toFhirParameters(values)
        Assertions.assertEquals(
            listOf("a", "b", "c", "d", "d"),
            parametersOf(parameters).map { nameOf(it) },
        )
        Assertions.assertEquals(values, converter.toCqlParameters(parameters))
        Assertions.assertEquals(
            listOf("a", "b", "c", "d"),
            converter.toCqlParameters(parameters).keys.toList(),
        )
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("versions")
    fun aDeclaredTypeIsUsedInsteadOfTheValuesType(version: FhirVersionEnum) {
        val converter = FhirTypeConverterFactory().create(version)
        val parameters = context(version).getResourceDefinition("Parameters").newInstance()
        converter.addFhirParameter(
            parameters as IBaseParameters,
            NAME,
            null,
            "Interval<System.Integer>",
        )
        converter.addFhirParameter(
            parameters,
            "empty",
            emptyList<Value?>().toCqlList(),
            "List<FHIR.Encounter>",
        )

        val written = parametersOf(parameters)
        Assertions.assertEquals("Interval<System.Integer>", cqlTypeOf(written[0]))
        Assertions.assertEquals("List<FHIR.Encounter>", cqlTypeOf(written[1]))
        Assertions.assertEquals(
            mapOf(NAME to null, "empty" to emptyList<Value?>().toCqlList()),
            converter.toCqlParameters(parameters),
        )
    }

    @Test
    fun r4ParametersJson() {
        // The whole Parameters resource for a few values, in R4: each cqf-cqlType is on a
        // parameter or part, and the FHIR values have none
        val converter = FhirTypeConverterFactory().create(FhirVersionEnum.R4)
        val parameters =
            converter.toFhirParameters(
                linkedMapOf(
                    "long" to 5L.toCqlLong(),
                    "range" to Interval(1.toCqlInteger(), true, 5.toCqlInteger(), true),
                    "list" to listOf(1.toCqlInteger(), null).toCqlList(),
                    "tuple" to
                        Tuple(
                            linkedMapOf(
                                "id" to "x".toCqlString(),
                                "values" to listOf(1.5.toBigDecimal().toCqlDecimal()).toCqlList(),
                                "missing" to null,
                            )
                        ),
                )
            )
        val expected =
            """{ "resourceType": "Parameters", "parameter": [
                { "name": "long", ${cqlType("System.Long")}, "valueString": "5" },
                { "name": "range", ${cqlType("Interval<System.Integer>")}, "valueRange": { "low": { "value": 1 }, "high": { "value": 5 } } },
                { "name": "list", ${cqlType("List<System.Integer>")}, "valueInteger": 1 },
                { "name": "list", ${cqlType("List<System.Integer>")}, "_valueBoolean": { ${dataAbsentReason()} } },
                { "name": "tuple", ${cqlType("Tuple { id System.String, values List<System.Decimal>, missing System.Any }")}, "part": [
                    { "name": "id", ${cqlType("System.String")}, "valueString": "x" },
                    { "name": "values", ${cqlType("List<System.Decimal>")}, "valueDecimal": 1.5 },
                    { "name": "missing", ${cqlType("System.Any")}, "_valueBoolean": { ${dataAbsentReason()} } }
                ] }
            ] }"""
        assertR4Json(parameters, expected)
    }

    private fun assertR4Json(values: Map<String, Value?>, expected: String) {
        val converter = FhirTypeConverterFactory().create(FhirVersionEnum.R4)
        val parameters = converter.toFhirParameters(values)
        assertR4Json(parameters, expected)
        Assertions.assertEquals(values, converter.toCqlParameters(parameters))
        Assertions.assertEquals(
            values,
            converter.toCqlParameters(parsed(FhirVersionEnum.R4, expected)),
        )
    }

    private fun assertR4Json(parameters: IBaseParameters, expected: String) {
        val context = context(FhirVersionEnum.R4)
        Assertions.assertEquals(
            context.newJsonParser().encodeResourceToString(parsed(FhirVersionEnum.R4, expected)),
            context.newJsonParser().encodeResourceToString(parameters),
        )
    }

    @Test
    fun nestedListsJson() {
        // The IG's Nested Lists example: each element of the outer List is a parameter, whose
        // parts, named element, are the elements of the inner List
        assertR4Json(
            linkedMapOf(
                "CQLListListExample" to listOf(ints(1, 2, 3), ints(4, 5, 6)).toCqlList() as Value?
            ),
            """{ "resourceType": "Parameters", "parameter": [
                { "name": "CQLListListExample", ${cqlType("List<List<System.Integer>>")}, "part": [
                    { "name": "element", "valueInteger": 1 },
                    { "name": "element", "valueInteger": 2 },
                    { "name": "element", "valueInteger": 3 } ] },
                { "name": "CQLListListExample", ${cqlType("List<List<System.Integer>>")}, "part": [
                    { "name": "element", "valueInteger": 4 },
                    { "name": "element", "valueInteger": 5 },
                    { "name": "element", "valueInteger": 6 } ] }
            ] }""",
        )
    }

    @Test
    fun nestedEmptyListsJson() {
        // The IG's Nested Empty Lists example: an empty List is a single entry with
        // cqf-isEmptyList, where its elements would otherwise be. So { { } } is one parameter
        // with one element part with cqf-isEmptyList, distinct from { }, which is one parameter
        // with cqf-isEmptyList and no parts
        val converter = FhirTypeConverterFactory().create(FhirVersionEnum.R4)
        val parameters = converter.toFhirParameters(emptyMap())
        val type = "List<List<System.Integer>>"
        converter.addFhirParameter(parameters, "CQLListEmptyListExample", list(ints()), type)
        converter.addFhirParameter(parameters, "CQLEmptyListListExample", list(), type)
        converter.addFhirParameter(
            parameters,
            "nested",
            list(list(list())),
            "List<List<List<System.Integer>>>",
        )
        converter.addFhirParameter(parameters, "some", list(ints(), ints(1)), type)
        assertR4Json(
            parameters,
            """{ "resourceType": "Parameters", "parameter": [
                { "name": "CQLListEmptyListExample", ${cqlType(type)}, "part": [
                    { "name": "element", "_valueBoolean": { ${isEmptyList()} } } ] },
                { "name": "CQLEmptyListListExample", ${cqlType(type)}, "_valueBoolean": { ${isEmptyList()} } },
                { "name": "nested", ${cqlType("List<List<List<System.Integer>>>")}, "part": [
                    { "name": "element", "part": [
                        { "name": "element", "_valueBoolean": { ${isEmptyList()} } } ] } ] },
                { "name": "some", ${cqlType(type)}, "part": [
                    { "name": "element", "_valueBoolean": { ${isEmptyList()} } } ] },
                { "name": "some", ${cqlType(type)}, "part": [
                    { "name": "element", "valueInteger": 1 } ] }
            ] }""",
        )
        Assertions.assertEquals(
            linkedMapOf(
                "CQLListEmptyListExample" to list(ints()),
                "CQLEmptyListListExample" to list(),
                "nested" to list(list(list())),
                "some" to list(ints(), ints(1)),
            ),
            converter.toCqlParameters(parameters),
        )
    }

    @Test
    fun emptyTupleJson() {
        // The IG's Empty Tuples example
        assertR4Json(
            linkedMapOf("CQLEmptyTupleExample" to Tuple() as Value?),
            """{ "resourceType": "Parameters", "parameter": [
                { "name": "CQLEmptyTupleExample", ${cqlType("Tuple { }")}, "_valueBoolean": { "extension": [ { "url": "$EMPTY_TUPLE_EXT_URL", "valueBoolean": true } ] } }
            ] }""",
        )
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("versions")
    fun tuplesAreParametersWithParts(version: FhirVersionEnum) {
        val converter = FhirTypeConverterFactory().create(version)
        val tuple =
            Tuple(linkedMapOf("a" to 1.toCqlInteger(), "b" to Tuple(linkedMapOf("c" to null))))

        val parameter = converter.toFhirTuple(tuple)!!
        Assertions.assertEquals(
            "Tuple { a System.Integer, b Tuple { c System.Any } }",
            cqlTypeOf(parameter),
        )
        val parts = partsOf(parameter)
        Assertions.assertEquals(listOf("a", "b"), parts.map { nameOf(it) })
        Assertions.assertEquals("System.Integer", cqlTypeOf(parts[0]))
        Assertions.assertEquals("Tuple { c System.Any }", cqlTypeOf(parts[1]))
        Assertions.assertEquals(tuple, converter.toCqlTuple(parameter))

        val empty = converter.toFhirTuple(Tuple())!!
        Assertions.assertEquals("Tuple { }", cqlTypeOf(empty))
        Assertions.assertTrue(hasExtension(valueOf(empty)!!, EMPTY_TUPLE_EXT_URL))
        Assertions.assertEquals(Tuple(), converter.toCqlTuple(empty))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("versions")
    fun nullsAndEmptyListsHaveNoValue(version: FhirVersionEnum) {
        val converter = FhirTypeConverterFactory().create(version)
        val parameters =
            converter.toFhirParameters(
                linkedMapOf("null" to null, "empty" to emptyList<Value?>().toCqlList())
            )
        val (nullParameter, emptyParameter) = parametersOf(parameters)
        Assertions.assertEquals("System.Any", cqlTypeOf(nullParameter))
        Assertions.assertTrue(hasExtension(valueOf(nullParameter)!!, DATA_ABSENT_REASON_EXT_URL))
        Assertions.assertEquals("List<System.Any>", cqlTypeOf(emptyParameter))
        Assertions.assertTrue(hasExtension(valueOf(emptyParameter)!!, EMPTY_LIST_EXT_URL))
    }

    /**
     * A CQL value, the cqf-cqlType of the parameters it is written as, and how many parameters that
     * is.
     */
    class Case(
        val name: String,
        val value: Value?,
        val cqlType: String?,
        val count: Int = 1,
        /** False for a value the FHIR version can't hold */
        val inVersion: (FhirVersionEnum) -> Boolean = { true },
    ) {
        override fun toString() = name
    }

    /**
     * The Tuple type specifier written for an element named for each CQL keyword, and for names
     * that need quoting for other reasons, compiles as a type specifier.
     */
    @Test
    fun tupleTypeSpecifiersCompile() {
        val converter = FhirTypeConverterFactory().create(FhirVersionEnum.R4)
        val names = keywords + listOf("id", "value", "Date of Birth", "a\"b", "1st")
        val failures =
            names.mapNotNull { name ->
                val specifier =
                    converter.toCqlTypeSpecifier(Tuple(linkedMapOf(name to 1.toCqlInteger())))
                val compiler = CqlCompiler(libraryManager = LibraryManager(ModelManager()))
                compiler.run("library Specifier define X: null as $specifier")
                if (compiler.exceptions.none { it.severity == ErrorSeverity.Error }) null
                else specifier
            }
        Assertions.assertEquals(emptyList<String>(), failures)
    }

    companion object {
        private const val NAME = "result"

        private val versions =
            listOf(
                FhirVersionEnum.DSTU2_HL7ORG,
                FhirVersionEnum.DSTU3,
                FhirVersionEnum.R4,
                FhirVersionEnum.R5,
            )

        /** DSTU2 and DSTU3 have neither integer64 nor a mapping of System.Long to another type. */
        private val hasLong = { version: FhirVersionEnum ->
            version == FhirVersionEnum.R4 || version == FhirVersionEnum.R5
        }

        private val code =
            Code().withSystem("http://loinc.org").withCode("8480-6").withDisplay("Systolic")

        private fun quantity(value: String, unit: String) =
            Quantity().withValue(BigDecimal(value)).withUnit(unit)

        private val cases =
            listOf(
                Case("Boolean", true.toCqlBoolean(), "System.Boolean"),
                Case("Integer", 5.toCqlInteger(), "System.Integer"),
                Case("Long", 5000000000L.toCqlLong(), "System.Long", inVersion = hasLong),
                Case("Decimal", BigDecimal("1.50").toCqlDecimal(), "System.Decimal"),
                Case("String", "hello".toCqlString(), "System.String"),
                Case("Date", Date(2024, 1, 15), "System.Date"),
                Case(
                    "DateTime",
                    DateTime("2024-01-15T10:30:00.123", ZoneOffset.UTC),
                    "System.DateTime",
                ),
                Case("Time", Time("10:30:00"), "System.Time"),
                Case("Quantity", quantity("5.5", "mg"), "System.Quantity"),
                Case(
                    "Ratio",
                    Ratio().withNumerator(quantity("1", "mg")).withDenominator(quantity("2", "mL")),
                    "System.Ratio",
                ),
                Case("Code", code, "System.Code"),
                Case(
                    "Concept",
                    Concept().withCodes(listOf(code)).withDisplay("Blood pressure"),
                    "System.Concept",
                ),
                Case(
                    "Interval<System.Integer>",
                    Interval(1.toCqlInteger(), true, 5.toCqlInteger(), true),
                    "Interval<System.Integer>",
                ),
                Case(
                    "Interval<System.Long>",
                    Interval(1L.toCqlLong(), true, 5L.toCqlLong(), true),
                    "Interval<System.Long>",
                ),
                Case(
                    "Interval<System.Decimal>",
                    Interval(BigDecimal("1.5").toCqlDecimal(), true, null, false),
                    "Interval<System.Decimal>",
                ),
                Case(
                    "Interval<System.Quantity>",
                    Interval(quantity("1", "mg"), true, quantity("5", "mg"), true),
                    "Interval<System.Quantity>",
                ),
                Case(
                    "Interval<System.Date>",
                    Interval(Date(2024, 1, 1), true, Date(2024, 1, 31), true),
                    "Interval<System.Date>",
                ),
                Case(
                    "Interval<System.DateTime>",
                    Interval(
                        DateTime("2024-01-01T10:30:00.000", ZoneOffset.UTC),
                        true,
                        DateTime("2024-01-31T10:30:00.000", ZoneOffset.UTC),
                        true,
                    ),
                    "Interval<System.DateTime>",
                ),
                Case(
                    "Interval<System.Time>",
                    Interval(Time("10:30:00"), true, Time("11:30:00"), true),
                    "Interval<System.Time>",
                ),
                Case(
                    "Interval<System.Date> with neither boundary",
                    Interval(null, false, null, true, dateTypeName),
                    "Interval<System.Date>",
                ),
                Case("null", null, "System.Any"),
                Case(
                    "List<System.Integer>",
                    listOf(1.toCqlInteger(), 2.toCqlInteger(), 3.toCqlInteger()).toCqlList(),
                    "List<System.Integer>",
                    3,
                ),
                Case(
                    "List<System.Integer> of one",
                    listOf(1.toCqlInteger()).toCqlList(),
                    "List<System.Integer>",
                ),
                Case(
                    "List<System.Integer> with a null",
                    listOf(1.toCqlInteger(), null).toCqlList(),
                    "List<System.Integer>",
                    2,
                ),
                Case("empty List", emptyList<Value?>().toCqlList(), "List<System.Any>"),
                Case(
                    "List<Interval<System.Integer>>",
                    listOf(Interval(1.toCqlInteger(), true, 5.toCqlInteger(), true)).toCqlList(),
                    "List<Interval<System.Integer>>",
                ),
                Case(
                    "List<System.Long>",
                    listOf(1L.toCqlLong(), 2L.toCqlLong()).toCqlList(),
                    "List<System.Long>",
                    2,
                    hasLong,
                ),
                Case(
                    "List of Integers and Strings",
                    listOf(1.toCqlInteger(), "a".toCqlString()).toCqlList(),
                    "List<Choice<System.Integer, System.String>>",
                    2,
                ),
                Case(
                    "Tuple",
                    Tuple(
                        linkedMapOf(
                            "a" to 1.toCqlInteger(),
                            "b" to Interval(Date(2024, 1, 1), true, null, true),
                            "c" to null,
                        )
                    ),
                    "Tuple { a System.Integer, b Interval<System.Date>, c System.Any }",
                ),
                Case(
                    "Tuple with a List and a Tuple",
                    Tuple(
                        linkedMapOf(
                            "list" to listOf(1.toCqlInteger(), 2.toCqlInteger()).toCqlList(),
                            "one" to listOf("x".toCqlString()).toCqlList(),
                            "empty" to emptyList<Value?>().toCqlList(),
                            "tuple" to Tuple(linkedMapOf("time" to Time("10:30"))),
                        )
                    ),
                    "Tuple { list List<System.Integer>, one List<System.String>, empty List<System.Any>, tuple Tuple { time System.Time } }",
                ),
                Case("empty Tuple", Tuple(), "Tuple { }"),
                Case(
                    "Tuple with a name that isn't a simple identifier",
                    Tuple(linkedMapOf("Date of Birth" to Date(2024, 1, 15), "id" to null)),
                    "Tuple { \"Date of Birth\" System.Date, id System.Any }",
                ),
                // A keyword CQL doesn't take as an element name is quoted, one it does isn't
                Case(
                    "Tuple with keywords for names",
                    Tuple(
                        linkedMapOf(
                            "day" to 1.toCqlInteger(),
                            "Code" to 2.toCqlInteger(),
                            "code" to 3.toCqlInteger(),
                        )
                    ),
                    "Tuple { \"day\" System.Integer, \"Code\" System.Integer, code System.Integer }",
                ),
                Case(
                    "Tuple with an empty Tuple",
                    Tuple(linkedMapOf("empty" to Tuple())),
                    "Tuple { empty Tuple { } }",
                ),
                Case("List of Lists", list(ints(1, 2), ints(3)), "List<List<System.Integer>>", 2),
                Case("List of an empty List", list(list()), "List<List<System.Any>>"),
                Case(
                    "List of Lists, one empty",
                    list(ints(), ints(1)),
                    "List<List<System.Integer>>",
                    2,
                ),
                Case(
                    "List of Lists with a null",
                    list(list(1.toCqlInteger(), null), null),
                    "List<List<System.Integer>>",
                    2,
                ),
                Case(
                    "List of Lists of Lists",
                    list(list(ints(1), ints()), list()),
                    "List<List<List<System.Integer>>>",
                    2,
                ),
                Case(
                    "List of Lists of Tuples",
                    list(list(Tuple(linkedMapOf("a" to 1.toCqlInteger())))),
                    "List<List<Tuple { a System.Integer }>>",
                ),
                Case(
                    "List of Lists of Intervals",
                    list(list(Interval(1.toCqlInteger(), true, 5.toCqlInteger(), true))),
                    "List<List<Interval<System.Integer>>>",
                ),
                Case(
                    "Tuple with a List of Lists",
                    Tuple(linkedMapOf("lists" to list(ints(1), ints()))),
                    "Tuple { lists List<List<System.Integer>> }",
                ),
                Case(
                    "List of Tuples",
                    listOf(
                            Tuple(linkedMapOf("a" to 1.toCqlInteger())),
                            Tuple(linkedMapOf("a" to 2.toCqlInteger())),
                        )
                        .toCqlList(),
                    "List<Tuple { a System.Integer }>",
                    2,
                ),
            )

        @JvmStatic fun versions(): Stream<FhirVersionEnum> = versions.stream()

        @JvmStatic
        fun cases(): Stream<Arguments> {
            return versions.stream().flatMap { version ->
                cases.filter { it.inVersion(version) }.stream().map { Arguments.of(version, it) }
            }
        }

        /** Every keyword of the CQL grammar (cql.g4 and fhirpath.g4) that could be a name. */
        private val keywords =
            ("Choice Code Concept Interval List Tuple after aggregate all and as asc ascending " +
                    "before between by called case cast code codesystem codesystems collapse " +
                    "concept contains context convert date day days default define desc " +
                    "descending difference display distinct div duration during else end ends " +
                    "except exists expand external false flatten fluent from function hour hours " +
                    "if implies in include includes intersect is let library maximum meets " +
                    "millisecond milliseconds minimum minute minutes mod month months not null " +
                    "occurs of or overlaps parameter per point predecessor private properly " +
                    "public return returns same second seconds singleton sort start starting " +
                    "starts successor then time timezone timezoneoffset to true union using " +
                    "valueset version week weeks when where width with within without xor year " +
                    "years")
                .split(" ")

        private fun ints(vararg values: Int) = values.map { it.toCqlInteger() }.toCqlList()

        private fun list(vararg values: Value?) = values.toList().toCqlList()

        private fun isEmptyList() =
            """"extension": [ { "url": "$EMPTY_LIST_EXT_URL", "valueBoolean": true } ]"""

        private fun cqlType(type: String) =
            """"extension": [ { "url": "$CQL_TYPE_EXT_URL", "valueString": "$type" } ]"""

        private fun dataAbsentReason() =
            """"extension": [ { "url": "$DATA_ABSENT_REASON_EXT_URL", "valueCode": "unknown" } ]"""

        /** The FHIR context for a version, with a parser that fails on anything it can't read. */
        private fun context(version: FhirVersionEnum): FhirContext {
            val context = FhirContext.forCached(version)
            context.setParserErrorHandler(StrictErrorHandler())
            return context
        }

        private fun parsed(version: FhirVersionEnum, json: String): IBaseParameters =
            context(version).newJsonParser().parseResource(json) as IBaseParameters

        /** Fails if any FHIR value in the parameters, at any depth, has cqf-cqlType. */
        private fun assertNoCqlTypeOnValues(version: FhirVersionEnum, parameters: List<IBase>) {
            for (parameter in parameters) {
                valueOf(parameter)?.let { value ->
                    val withCqlType =
                        extensionsIn(context(version), value).filter { it.url == CQL_TYPE_EXT_URL }
                    Assertions.assertEquals(emptyList<Any>(), withCqlType, "cqf-cqlType on a value")
                }
                assertNoCqlTypeOnValues(version, partsOf(parameter))
            }
        }

        /** Every extension on a FHIR element and its descendants. */
        private fun extensionsIn(context: FhirContext, element: IBase): List<IBaseExtension<*, *>> {
            val extensions = (element as? IBaseHasExtensions)?.extension.orEmpty()
            val inExtensions =
                extensions.mapNotNull { it.value }.flatMap { extensionsIn(context, it) }
            val definition = context.getElementDefinition(element.javaClass)
            val children =
                (definition as? BaseRuntimeElementCompositeDefinition<*>)
                    ?.children
                    .orEmpty()
                    .filter {
                        it.elementName != "extension" && it.elementName != "modifierExtension"
                    }
                    .flatMap { it.accessor.getValues(element) }
            return extensions + inExtensions + children.flatMap { extensionsIn(context, it) }
        }

        private fun cqlTypeOf(parameter: IBase): String? {
            return (parameter as IBaseHasExtensions)
                .extension
                .singleOrNull { it.url == CQL_TYPE_EXT_URL }
                ?.let { (it.value as IPrimitiveType<*>).valueAsString }
        }

        private fun hasExtension(value: IBase, url: String): Boolean {
            return (value as IBaseHasExtensions).extension.any { it.url == url }
        }

        private fun parametersOf(parameters: IBaseParameters): List<IBase> =
            invoke(parameters, "getParameter") as List<IBase>

        private fun partsOf(parameter: IBase): List<IBase> =
            invoke(parameter, "getPart") as List<IBase>

        private fun nameOf(parameter: IBase): String? = invoke(parameter, "getName") as String?

        private fun valueOf(parameter: IBase): IBase? {
            val value = invoke(parameter, "getValue") as IBase?
            return value?.takeUnless { it.isEmpty } ?: invoke(parameter, "getResource") as IBase?
        }

        @Suppress("UNCHECKED_CAST")
        private fun invoke(target: Any, method: String): Any? =
            target.javaClass.getMethod(method).invoke(target)
    }
}
