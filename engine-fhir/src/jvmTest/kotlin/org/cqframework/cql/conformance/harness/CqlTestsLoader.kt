package org.cqframework.cql.conformance.harness

import jakarta.xml.bind.JAXB
import java.nio.file.Files
import java.nio.file.Path
import org.cqframework.cql.conformance.ConformanceTest
import org.cqframework.cql.conformance.TestIds
import org.hl7.cqltests.model.Tests

/** Loads the upstream cql-tests XML files via the classes generated from the upstream schema. */
object CqlTestsLoader {
    fun load(cqlDir: Path): List<ConformanceTest> {
        val files =
            Files.list(cqlDir).use { s ->
                s.filter { it.fileName.toString().endsWith(".xml") }
                    .sorted(compareBy { it.fileName.toString() })
                    .toList()
            }
        val tests = mutableListOf<ConformanceTest>()
        val seen = HashSet<String>()
        for (path in files) {
            val file = path.fileName.toString().removeSuffix(".xml")
            val suite = JAXB.unmarshal(path.toFile(), Tests::class.java)
            for (group in suite.group) {
                for (test in group.test) {
                    require(!test.name.isNullOrBlank()) {
                        "Unnamed test in $file / ${group.name}; names are required for stable IDs"
                    }
                    val id = TestIds.build(file, group.name ?: "", test.name)
                    require(seen.add(id)) { "Duplicate test id '$id'" }
                    tests += map(id, file, test)
                }
            }
        }
        return tests
    }

    private fun map(id: String, file: String, test: org.hl7.cqltests.model.Test): ConformanceTest {
        val problems = mutableListOf<String>()
        if (test.library != null) problems += "library"
        if (test.expression == null) problems += "no expression"
        if (test.mode != null) problems += "mode"
        if (test.inputfile != null) problems += "inputfile"
        if (test.isPredicate == true) problems += "predicate"
        if (test.isSkipStaticCheck == true) problems += "skipStaticCheck"
        if (test.output.size > 1) problems += "multiple outputs"
        if (test.output.any { it.type != null || it.name != null }) problems += "typed/named output"
        return ConformanceTest(
            id = id,
            file = file,
            version = test.version,
            versionTo = test.versionTo,
            expression = test.expression?.value ?: "",
            invalid = test.expression?.invalid?.value(),
            output = test.output.firstOrNull()?.value,
            unsupported = if (problems.isEmpty()) null else problems.joinToString(", "),
        )
    }
}
