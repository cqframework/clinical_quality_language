package org.opencds.cqf.cql.engine.fhir.converter

/**
 * Names as CQL takes them in a type specifier, such as the cqf-cqlType extension gives, quoted
 * where CQL requires it. The engine's FHIR type converters and the data requirements in elm-fhir
 * both write type specifiers with these, so a ParameterDefinition and the parameter that carries
 * its value agree.
 */
object CqlIdentifiers {
    private val simpleIdentifier = Regex("[A-Za-z_][A-Za-z0-9_]*")

    /**
     * The keywords of the CQL grammar (cql.g4 and fhirpath.g4) that its `referentialIdentifier`
     * doesn't take, so a Tuple element with one of these names must be quoted. The others, listed
     * under `keywordIdentifier`, such as `code`, `date` and `where`, can be element names as they
     * are.
     */
    private val reservedWords =
        setOf(
            "Choice",
            "Code",
            "Concept",
            "Interval",
            "List",
            "Tuple",
            "after",
            "aggregate",
            "all",
            "and",
            "as",
            "before",
            "between",
            "case",
            "cast",
            "collapse",
            "convert",
            "day",
            "days",
            "difference",
            "distinct",
            "duration",
            "during",
            "else",
            "exists",
            "expand",
            "external",
            "false",
            "flatten",
            "from",
            "hour",
            "hours",
            "if",
            "in",
            "is",
            "let",
            "maximum",
            "millisecond",
            "milliseconds",
            "minimum",
            "minute",
            "minutes",
            "month",
            "months",
            "not",
            "null",
            "occurs",
            "of",
            "or",
            "per",
            "point",
            "properly",
            "return",
            "returns",
            "same",
            "second",
            "seconds",
            "singleton",
            "sort",
            "then",
            "to",
            "true",
            "week",
            "weeks",
            "when",
            "with",
            "within",
            "without",
            "year",
            "years",
        )

    /**
     * [name] as a CQL identifier, such as the name of a type: as it is when it is a simple
     * identifier, and otherwise quoted, such as `"observation-bmi"`.
     */
    @JvmStatic
    fun identifier(name: String): String {
        return if (simpleIdentifier.matches(name)) name else quoted(name)
    }

    /**
     * [name] as a Tuple element name in a Tuple type specifier: quoted when it isn't a simple
     * identifier, such as `"Date of Birth"`, or when it is a keyword that CQL doesn't take as an
     * element name, such as `day`, `Code` or `return`. Keywords that CQL does take, such as `code`,
     * `date` or `where`, aren't quoted.
     */
    @JvmStatic
    fun tupleElementName(name: String): String {
        return if (name in reservedWords) quoted(name) else identifier(name)
    }

    private fun quoted(name: String): String {
        return "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    }
}
