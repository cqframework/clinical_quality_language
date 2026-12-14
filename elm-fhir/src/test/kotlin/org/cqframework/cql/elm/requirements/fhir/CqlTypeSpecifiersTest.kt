package org.cqframework.cql.elm.requirements.fhir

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
    fun aTypeWithNoTypeSpecifierHasNone() {
        assertNull(CqlTypeSpecifiers.of(null))
        assertNull(CqlTypeSpecifiers.of(ListType(TypeParameter("T"))))
    }
}
