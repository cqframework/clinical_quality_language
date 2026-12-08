package org.cqframework.cql.cql2elm.cli

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import org.hl7.elm_modelinfo.r1.serializing.parseModelInfoXml
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ModelInfoCommandTest {
    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()

    private fun run(vararg args: String): Int =
        ModelInfoCommand.run(arrayOf(*args), PrintStream(out), PrintStream(err))

    @Test
    fun writesModelInfoAndCommonLibrary() {
        val ig = File(javaClass.getResource("example.fhir.differential")!!.toURI())
        val output = Files.createTempDirectory("modelinfo").toFile()
        assertEquals(0, run("--ig", ig.path, "--output", output.path), err.toString())

        val xml = File(output, "Differential-ModelInfo.xml").readText()
        assertTrue(xml.lines().size > 10, "indented")
        val model = parseModelInfoXml(xml)
        assertEquals("Differential", model.name)
        assertEquals("1.0.0", model.version)
        val library = File(output, "DifferentialCommon.cql").readText()
        assertTrue("define fluent function flag(patient FHIR.Patient):" in library, library)
        assertTrue("Wrote Differential 1.0.0" in out.toString(), out.toString())
    }

    @Test
    fun writesTheFhirModelAndFhirHelpers() {
        val output = Files.createTempDirectory("modelinfo").toFile()
        assertEquals(
            0,
            run("--ig", "hl7.fhir.r4.core#4.0.1", "--output", output.path),
            err.toString(),
        )

        val model = parseModelInfoXml(File(output, "FHIR-ModelInfo.xml").readText())
        assertEquals("FHIR", model.name)
        assertEquals("4.0.1", model.version)
        val helpers = File(output, "FHIRHelpers.cql").readText()
        assertTrue("library FHIRHelpers version '4.0.1'" in helpers, helpers.take(500))

        assertEquals(
            1,
            run("--ig", "hl7.fhir.r4.core#4.0.1", "--use-published", "--output", output.path),
        )
        assertTrue("published" in err.toString(), err.toString())
    }

    @Test
    fun printsHelp() {
        assertEquals(0, run("--help"))
        assertTrue("--ig" in out.toString())
    }

    @Test
    fun rejectsMissingOptions() {
        assertEquals(1, run("--output", "out"))
        assertTrue("ig" in err.toString(), err.toString())
    }
}
