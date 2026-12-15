package org.cqframework.cql.elm.requirements.fhir

import org.cqframework.cql.cql2elm.CqlCompiler
import org.cqframework.cql.cql2elm.CqlCompilerException.ErrorSeverity
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.ModelManager
import org.hl7.cql.model.ChoiceType
import org.hl7.cql.model.ClassType
import org.hl7.cql.model.IntervalType
import org.hl7.cql.model.ListType
import org.hl7.cql.model.ProfileType
import org.hl7.cql.model.SimpleType
import org.hl7.cql.model.TupleType
import org.hl7.cql.model.TupleTypeElement
import org.hl7.cql.model.TypeParameter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * The cqf-cqlType of a ParameterDefinition must be valid CQL type specifier syntax (Using CQL with
 * FHIR, Conformance Requirement 4.3), the same as the engine writes on Parameters.
 */
internal class CqlTypeSpecifiersTest {

    private val integer = SimpleType("System.Integer")
    private val string = SimpleType("System.String")
    private val dateTime = SimpleType("System.DateTime")
    private val encounter = ClassType("FHIR.Encounter", null)

    @Test
    fun namedTypes() {
        assertEquals("System.Integer", CqlTypeSpecifiers.of(integer))
        assertEquals("FHIR.Encounter", CqlTypeSpecifiers.of(encounter))
    }

    @Test
    fun listAndIntervalTypes() {
        assertEquals("List<FHIR.Encounter>", CqlTypeSpecifiers.of(ListType(encounter)))
        assertEquals("Interval<System.DateTime>", CqlTypeSpecifiers.of(IntervalType(dateTime)))
        assertEquals(
            "List<List<System.Integer>>",
            CqlTypeSpecifiers.of(ListType(ListType(integer))),
        )
    }

    @Test
    fun tupleTypesHaveNoColons() {
        val tuple =
            TupleType(
                listOf(
                    TupleTypeElement("id", string),
                    TupleTypeElement("period", IntervalType(dateTime)),
                )
            )
        assertEquals(
            "Tuple { id System.String, period Interval<System.DateTime> }",
            CqlTypeSpecifiers.of(tuple),
        )
        assertEquals("Tuple { }", CqlTypeSpecifiers.of(TupleType(emptyList())))
        assertEquals(
            "List<Tuple { x Tuple { } }>",
            CqlTypeSpecifiers.of(
                ListType(TupleType(listOf(TupleTypeElement("x", TupleType(emptyList())))))
            ),
        )
    }

    @Test
    fun choiceTypes() {
        assertEquals(
            "Choice<System.Integer, System.String>",
            CqlTypeSpecifiers.of(ChoiceType(integer, string)),
        )
    }

    @Test
    fun namesThatAreNotSimpleIdentifiersAreQuoted() {
        assertEquals(
            "List<QICore.\"observation-bmi\">",
            CqlTypeSpecifiers.of(ListType(ProfileType("QICore.observation-bmi", null))),
        )
        assertEquals(
            "Tuple { \"Date of Birth\" System.DateTime }",
            CqlTypeSpecifiers.of(TupleType(listOf(TupleTypeElement("Date of Birth", dateTime)))),
        )
    }

    @Test
    fun anUnqualifiedNameIsQuotedToo() {
        assertEquals("Widget", CqlTypeSpecifiers.of(ClassType("Widget", null)))
        assertEquals("\"my-widget\"", CqlTypeSpecifiers.of(ClassType("my-widget", null)))
    }

    @Test
    fun tupleElementNamesThatAreKeywordsAreQuoted() {
        // Keywords that the grammar doesn't take as an element name are quoted; ones it takes,
        // such as code, aren't. A model type name, such as System.Code, isn't an element name
        assertEquals(
            "Tuple { \"day\" System.Integer, \"Code\" System.Code, code System.Code }",
            CqlTypeSpecifiers.of(
                TupleType(
                    listOf(
                        TupleTypeElement("day", integer),
                        TupleTypeElement("Code", SimpleType("System.Code")),
                        TupleTypeElement("code", SimpleType("System.Code")),
                    )
                )
            ),
        )
    }

    /**
     * The type specifier written for a Tuple whose element has each of these names compiles, for
     * the keywords that do and don't need quoting and for names that need it for other reasons.
     */
    @Test
    fun tupleTypeSpecifiersCompile() {
        val names =
            listOf(
                "where",
                "start",
                "value",
                "code",
                "date",
                "such",
                "define",
                "context",
                "display",
                "day",
                "Code",
                "List",
                "Tuple",
                "Interval",
                "Choice",
                "null",
                "true",
                "and",
                "from",
                "return",
                "with",
                "let",
                "sort",
                "all",
                "distinct",
                "exists",
                "Date of Birth",
                "Größe",
                "a\"b",
            )
        val failures =
            names.mapNotNull { name ->
                val specifier =
                    CqlTypeSpecifiers.of(TupleType(listOf(TupleTypeElement(name, integer))))
                val compiler = CqlCompiler(libraryManager = LibraryManager(ModelManager()))
                compiler.run("library Specifier define X: null as $specifier")
                if (compiler.exceptions.none { it.severity == ErrorSeverity.Error }) null
                else specifier
            }
        assertEquals(emptyList<String>(), failures)
    }

    @Test
    fun aTypeWithNoTypeSpecifierHasNone() {
        assertNull(CqlTypeSpecifiers.of(null))
        assertNull(CqlTypeSpecifiers.of(ListType(TypeParameter("T"))))
    }
}
