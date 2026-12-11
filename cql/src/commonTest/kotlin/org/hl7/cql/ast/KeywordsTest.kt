package org.hl7.cql.ast

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The keyword sets the Printer quotes by match the grammar, and a keyword used as a name in a tree
 * built in code prints so that it parses back as that name, wherever the name is.
 */
class KeywordsTest {

    private fun parses(text: String) = Builder().parseLibrary(text).problems.isEmpty()

    @Test
    fun knowsTheKeywords() {
        assertTrue("define" in Keywords.all && "and" in Keywords.all && "Interval" in Keywords.all)
        assertTrue("Patient" !in Keywords.all)
    }

    @Test
    fun keywordIdentifiersAreTheKeywordsAReferenceCanBe() {
        assertEquals(
            Keywords.keywordIdentifiers,
            Keywords.all.filter { parses("define X: A.$it") }.toSet(),
        )
    }

    @Test
    fun functionIdentifiersAreTheKeywordsAFunctionCalledWithADotCanBe() {
        assertEquals(
            Keywords.functionIdentifiers,
            Keywords.all.filter { parses("define X: A.$it()") }.toSet(),
        )
    }

    @Test
    fun typeNameIdentifiersAreTheOtherKeywordsATypeCanBe() {
        assertEquals(
            Keywords.keywordIdentifiers + Keywords.typeNameIdentifiers,
            Keywords.all.filter { parses("define X: A as $it") }.toSet(),
        )
    }

    @Test
    fun noKeywordCanNameADeclaration() {
        assertEquals(emptyList(), Keywords.all.filter { parses("define $it: 1") })
    }

    @Test
    fun printsAKeywordSoItParsesBackAsTheSameName() {
        val a = IdentifierExpression(QualifiedIdentifier(listOf(Identifier("A"))))
        fun type(name: String) = NamedTypeSpecifier(QualifiedIdentifier(listOf(Identifier(name))))
        val positions: List<Pair<String, (String) -> Expression>> =
            listOf(
                "external constant" to { k -> ExternalConstantExpression(Identifier(k)) },
                "property" to { k -> PropertyAccessExpression(a, Identifier(k)) },
                "function after a dot" to
                    { k ->
                        FunctionCallExpression(a, Identifier(k), listOf())
                    },
                "function" to { k -> FunctionCallExpression(null, Identifier(k), listOf()) },
                "reference" to
                    { k ->
                        IdentifierExpression(QualifiedIdentifier(listOf(Identifier(k))))
                    },
                "query source" to
                    { k ->
                        val source =
                            IdentifierExpression(
                                QualifiedIdentifier(listOf(Identifier("L"), Identifier(k)))
                            )
                        QueryExpression(
                            sources =
                                listOf(
                                    AliasedQuerySource(
                                        ExpressionQuerySource(source),
                                        Identifier("s"),
                                    )
                                ),
                            lets = emptyList(),
                            inclusions = emptyList(),
                        )
                    },
                "type" to { k -> AsExpression(a, type(k)) },
                "tuple element" to
                    { k ->
                        LiteralExpression(TupleLiteral(listOf(TupleElementValue(Identifier(k), a))))
                    },
            )
        val failures =
            positions.flatMap { (position, build) ->
                Keywords.all.mapNotNull { keyword ->
                    val printed = Printer.print(build(keyword))
                    val result = Builder().parseExpression(printed)
                    when {
                        result.problems.isNotEmpty() ->
                            "$position `$keyword`: `$printed` did not parse"
                        names(result.expression) != names(build(keyword)) ->
                            "$position `$keyword`: `$printed` parsed as ${result.expression}"
                        else -> null
                    }
                }
            }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    @Test
    fun printsAKeywordNamingADeclarationQuoted() {
        val library =
            Library(
                statements =
                    Keywords.all.sorted().map {
                        ExpressionDefinition(
                            name = Identifier(it),
                            expression = LiteralExpression(IntLiteral(1)),
                        )
                    }
            )
        val printed = Printer.print(library)
        val parsed = Builder().parseLibrary(printed)
        assertTrue(parsed.problems.isEmpty(), parsed.problems.joinToString { it.message })
        assertEquals(
            Keywords.all.sorted(),
            parsed.library.statements.map { (it as ExpressionDefinition).name.value },
        )
    }

    /** The structure of [expression], without how its names are written or where it is. */
    private fun names(expression: Expression): JsonElement =
        Json.encodeToJsonElement(Expression.serializer(), expression).withoutStyle()

    private fun JsonElement.withoutStyle(): JsonElement =
        when (this) {
            is JsonObject ->
                JsonObject(
                    filterKeys { it != "locator" && it != "style" }
                        .mapValues { it.value.withoutStyle() }
                )
            is JsonArray -> JsonArray(map { it.withoutStyle() })
            else -> this
        }
}
