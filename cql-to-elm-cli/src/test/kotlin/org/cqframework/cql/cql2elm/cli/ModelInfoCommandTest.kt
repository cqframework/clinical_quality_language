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

    /** A copy of the fixture package, which tests may change. */
    private fun fixtureCopy(): File {
        val copy = Files.createTempDirectory("package").toFile()
        File(javaClass.getResource("example.fhir.differential")!!.toURI())
            .copyRecursively(copy, overwrite = true)
        copy.walk().filter { it.name == ".index.json" }.forEach { it.delete() }
        return copy
    }

    private fun File.replaceIn(file: String, old: String, new: String) {
        val target = File(this, file)
        val text = target.readText()
        require(old in text) { "'$old' not in $target" }
        target.writeText(text.replace(old, new))
    }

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
    fun readsAPackageFolderAfreshAndLeavesItUnchanged() {
        val ig = fixtureCopy()
        val output = Files.createTempDirectory("modelinfo").toFile()
        assertEquals(0, run("--ig", ig.path, "--output", output.path), err.toString())
        assertTrue(ig.walk().none { it.name == ".index.json" }, "no index written")

        File(ig, "package/StructureDefinition-differential-flag.json").delete()
        File(ig, "package/StructureDefinition-differential-patient.json").delete()
        assertEquals(0, run("--ig", ig.path, "--output", output.path), err.toString())
        val library = File(output, "DifferentialCommon.cql").readText()
        assertTrue("flag" !in library, library)
    }

    @Test
    fun aPackageGivenOnTheCommandLineWinsOverADependency() {
        val ig = fixtureCopy()
        ig.replaceIn(
            "package/package.json",
            "\"name\": \"example.fhir.differential\"",
            "\"name\": \"example.fhir.a\"",
        )
        ig.replaceIn(
            "package/package.json",
            "\"hl7.fhir.r4.core\": \"4.0.1\"",
            "\"hl7.fhir.r4.core\": \"4.0.1\", \"example.fhir.differential\": \"1.0.0\"",
        )
        ig.replaceIn(
            "package/ImplementationGuide-example.fhir.differential.json",
            "\"name\": \"Differential\"",
            "\"name\": \"A\"",
        )
        val other = fixtureCopy()
        other.replaceIn("package/package.json", "\"version\": \"1.0.0\"", "\"version\": \"2.0.0\"")
        val output = Files.createTempDirectory("modelinfo").toFile()
        assertEquals(
            0,
            run("--ig", ig.path, "--package", other.path, "--output", output.path),
            err.toString(),
        )
        assertTrue(
            "warning: example.fhir.a#1.0.0 depends on example.fhir.differential#1.0.0; using 2.0.0" in
                err.toString(),
            err.toString(),
        )
    }

    @Test
    fun rejectsTwoVersionsOfOnePackage() {
        val other = fixtureCopy()
        other.replaceIn("package/package.json", "\"version\": \"1.0.0\"", "\"version\": \"2.0.0\"")
        val output = Files.createTempDirectory("modelinfo").toFile()
        assertEquals(
            1,
            run("--ig", fixtureCopy().path, "--package", other.path, "--output", output.path),
        )
        assertTrue(
            "error: example.fhir.differential is given as both 1.0.0 and 2.0.0" in err.toString(),
            err.toString(),
        )
    }

    @Test
    fun reportsAnErrorWithoutAStackTrace() {
        val output = Files.createTempDirectory("modelinfo").toFile()
        assertEquals(1, run("--ig", "no.such.pkg#1.0.0", "--output", output.path))
        assertTrue(err.toString().startsWith("error: "), err.toString())
        assertTrue("\tat " !in err.toString(), err.toString())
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
