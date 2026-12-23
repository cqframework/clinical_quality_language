package org.cqframework.fhir.npm

import java.io.File
import java.nio.file.Files
import org.hl7.fhir.utilities.npm.FilesystemPackageCacheManager
import org.hl7.fhir.utilities.npm.NpmPackage

/**
 * The shared FHIR package cache, `~/.fhir/packages`, so that packages are downloaded once for every
 * project and build. The test tasks that use it take turns (`cql.fhir-package-cache-conventions`),
 * since one process's cache manager can delete another's downloads in progress.
 */
internal val testPackageCache: FilesystemPackageCacheManager by lazy {
    FilesystemPackageCacheManager.Builder().build()
}

/** A package folder with these files, written to a temporary folder. */
@Suppress("LongParameterList")
internal fun packageFolder(
    name: String,
    version: String,
    dependencies: Map<String, String> = mapOf("hl7.fhir.r4.core" to "4.0.1"),
    files: Map<String, String>,
    canonical: String = "http://example.org/fhir/$name",
    type: String = "IG",
): NpmPackage {
    val root = Files.createTempDirectory(name).toFile()
    val folder = File(root, "package").apply { mkdirs() }
    File(folder, "package.json")
        .writeText(
            """
            {
              "name": "$name",
              "version": "$version",
              "canonical": "$canonical",
              "fhirVersions": ["4.0.1"],
              "type": "$type",
              "dependencies": {
                ${dependencies.entries.joinToString(",\n") { (id, v) -> "\"$id\": \"$v\"" }}
              }
            }
            """
                .trimIndent()
        )
    for ((file, content) in files) File(folder, file).writeText(content)
    return NpmPackage.fromFolder(root.path)
}

/** A copy of the fixture package [name], changed by [edit] on its `package` folder. */
internal fun Any.fixtureVariant(name: String, edit: (File) -> Unit): NpmPackage {
    val copy = Files.createTempDirectory(name).toFile()
    File(javaClass.getResource("packages/$name")!!.toURI()).copyRecursively(copy, overwrite = true)
    copy.walk().filter { it.name == ".index.json" }.forEach { it.delete() }
    edit(File(copy, "package"))
    return NpmPackage.fromFolder(copy.path)
}

/** Replaces [old], which must occur, with [new] in [file] of this folder. */
internal fun File.replaceIn(file: String, old: String, new: String) {
    val target = File(this, file)
    val text = target.readText()
    require(old in text) { "'$old' not in $target" }
    target.writeText(text.replace(old, new))
}
