package org.cqframework.cql.cql2elm.cli

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.file.Files
import java.util.Base64
import org.hl7.elm_modelinfo.r1.ClassInfo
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

    /**
     * A dependency that publishes its model: the IG's model builds on the published one, here with
     * its Patient class renamed, not on one generated from the dependency's StructureDefinitions.
     */
    @Test
    fun buildsOnTheModelADependencyPublishes() {
        val base = fixtureCopy()
        val generated = Files.createTempDirectory("modelinfo").toFile()
        assertEquals(0, run("--ig", base.path, "--output", generated.path), err.toString())
        val published =
            File(generated, "Differential-ModelInfo.xml")
                .readText()
                .replace("name=\"Patient\"", "name=\"PublishedPatient\"")
                .replace("Differential.Patient", "Differential.PublishedPatient")
                .replace("patientClassName=\"Patient\"", "patientClassName=\"PublishedPatient\"")
        publishModel(base, published)
        val derived = derivedPackage()
        val output = Files.createTempDirectory("modelinfo").toFile()
        assertEquals(
            0,
            run("--ig", derived.path, "--package", base.path, "--output", output.path),
            err.toString(),
        )
        val model = parseModelInfoXml(File(output, "Derived-ModelInfo.xml").readText())
        assertEquals(
            "Differential.PublishedPatient",
            model.typeInfo
                .filterIsInstance<ClassInfo>()
                .single {
                    it.identifier ==
                        "http://example.org/fhir/derived/StructureDefinition/derived-patient"
                }
                .baseType,
        )
    }

    /** Adds [xml] to the fixture copy [base] as the model it publishes. */
    private fun publishModel(base: File, xml: String) {
        File(base, "package/Library-Differential-ModelInfo.json")
            .writeText(
                """
                {
                  "resourceType": "Library",
                  "id": "Differential-ModelInfo",
                  "url": "http://example.org/fhir/differential/Library/Differential-ModelInfo",
                  "version": "1.0.0",
                  "name": "Differential",
                  "status": "draft",
                  "type": {
                    "coding": [
                      {
                        "system": "http://terminology.hl7.org/CodeSystem/library-type",
                        "code": "model-definition"
                      }
                    ]
                  },
                  "content": [
                    {
                      "contentType": "application/xml",
                      "data": "${Base64.getEncoder().encodeToString(xml.toByteArray())}"
                    }
                  ]
                }
                """
                    .trimIndent()
            )
    }

    /** An IG whose Patient profile is based on the fixture's. */
    private fun derivedPackage(): File {
        val derived = Files.createTempDirectory("derived").toFile()
        File(derived, "package").mkdirs()
        File(derived, "package/package.json")
            .writeText(
                """
                {
                  "name": "example.fhir.derived",
                  "version": "1.0.0",
                  "canonical": "http://example.org/fhir/derived",
                  "fhirVersions": ["4.0.1"],
                  "type": "IG",
                  "dependencies": {
                    "hl7.fhir.r4.core": "4.0.1",
                    "example.fhir.differential": "1.0.0"
                  }
                }
                """
                    .trimIndent()
            )
        File(derived, "package/ImplementationGuide-example.fhir.derived.json")
            .writeText(
                """
                {
                  "resourceType": "ImplementationGuide",
                  "id": "example.fhir.derived",
                  "url": "http://example.org/fhir/derived/ImplementationGuide/example.fhir.derived",
                  "name": "Derived",
                  "status": "draft",
                  "packageId": "example.fhir.derived",
                  "fhirVersion": ["4.0.1"]
                }
                """
                    .trimIndent()
            )
        File(derived, "package/StructureDefinition-derived-patient.json")
            .writeText(
                """
                {
                  "resourceType": "StructureDefinition",
                  "id": "derived-patient",
                  "url": "http://example.org/fhir/derived/StructureDefinition/derived-patient",
                  "name": "DerivedPatient",
                  "status": "draft",
                  "kind": "resource",
                  "abstract": false,
                  "type": "Patient",
                  "baseDefinition": "http://example.org/fhir/differential/StructureDefinition/differential-patient",
                  "derivation": "constraint",
                  "differential": { "element": [ { "id": "Patient", "path": "Patient" } ] }
                }
                """
                    .trimIndent()
            )
        return derived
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
