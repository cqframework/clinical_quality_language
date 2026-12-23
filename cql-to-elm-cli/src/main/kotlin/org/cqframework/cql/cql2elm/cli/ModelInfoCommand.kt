package org.cqframework.cql.cql2elm.cli

import java.io.File
import java.io.PrintStream
import java.io.StringReader
import java.io.StringWriter
import java.nio.file.Files
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.stream.StreamResult
import javax.xml.transform.stream.StreamSource
import joptsimple.OptionException
import joptsimple.OptionParser
import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.modelinfo.fhir.ModelInfoSettings
import org.cqframework.cql.modelinfo.fhir.writeModelInfoXml
import org.cqframework.fhir.npm.LibraryLoader
import org.cqframework.fhir.npm.NpmModelInfoProvider
import org.cqframework.fhir.npm.StructureDefinitionModelInfoProvider
import org.cqframework.fhir.npm.isFhirCore
import org.hl7.fhir.r5.context.ILoggingService
import org.hl7.fhir.utilities.npm.FilesystemPackageCacheManager
import org.hl7.fhir.utilities.npm.NpmPackage

/**
 * `modelinfo`: writes the model an IG's StructureDefinitions define, as `<Model>-ModelInfo.xml`,
 * and its Common library, as `<Model>Common.cql`. Given a FHIR core package, it writes the FHIR
 * model and FHIRHelpers instead.
 *
 * ```
 * cql-to-elm-cli modelinfo --ig hl7.fhir.us.core#6.1.0 --package hl7.fhir.us.cql#2.0.0 --output out
 * cql-to-elm-cli modelinfo --ig hl7.fhir.r5.core#5.0.0 --output out
 * ```
 *
 * `--ig` and `--package` take a package id and version, loaded from the FHIR package cache, or a
 * package folder (one holding `package/package.json`), read from a temporary copy so that its index
 * is built afresh and nothing is written to it. The packages they depend on are loaded from the
 * cache, `~/.fhir/packages` unless `--package-cache` names another; a version given with `--ig` or
 * `--package` is used in place of the one a package depends on, with a warning. Settings are found
 * in any of the packages, or given as files with `--settings`.
 *
 * The IG's model is built on the models of the packages it depends on as a library compiled in
 * those packages' company would get them: the one a package publishes, as
 * `Library/<name>-ModelInfo`, where there is one, else one generated from its StructureDefinitions.
 */
object ModelInfoCommand {
    const val NAME = "modelinfo"

    @Suppress("LongMethod", "ReturnCount")
    fun run(
        args: Array<String>,
        out: PrintStream = System.out,
        err: PrintStream = System.err,
    ): Int {
        val parser = OptionParser()
        val ig =
            parser
                .accepts(
                    "ig",
                    "The IG, or FHIR core package, to build the model for: id#version, or a " +
                        "package folder",
                )
                .withRequiredArg()
                .required()
        val extra =
            parser
                .accepts(
                    "package",
                    "Another package to load, such as one carrying the IG's model info settings",
                )
                .withRequiredArg()
        val settingsFiles =
            parser
                .accepts("settings", "A cql-modelinfosettings Parameters resource, as JSON")
                .withRequiredArg()
                .ofType(File::class.java)
        val output =
            parser
                .accepts("output", "The folder to write the model info and Common library to")
                .withRequiredArg()
                .ofType(File::class.java)
                .required()
        val packageCache =
            parser
                .accepts(
                    "package-cache",
                    "The FHIR package cache folder, ~/.fhir/packages if not given",
                )
                .withRequiredArg()
                .ofType(File::class.java)
        parser.accepts("help").forHelp()

        @Suppress("SpreadOperator")
        val options =
            try {
                parser.parse(*args)
            } catch (e: OptionException) {
                err.println(e.message)
                parser.printHelpOn(err)
                return 1
            }
        if (options.has("help")) {
            parser.printHelpOn(out)
            return 0
        }

        var loader: PackageLoader? = null
        @Suppress("TooGenericExceptionCaught")
        return try {
            val cache =
                options.valueOf(packageCache)?.let {
                    it.mkdirs()
                    FilesystemPackageCacheManager.Builder().withCacheFolder(it.path).build()
                } ?: FilesystemPackageCacheManager.Builder().build()
            val loaded =
                PackageLoader(cache, err)
                    .also { loader = it }
                    .load(listOf(ig.value(options)) + extra.values(options))
            val target = loaded.first()
            val settings =
                settingsFiles.values(options).map {
                    ModelInfoSettings.fromParametersJson(it.readText())
                }

            val modelManager = ModelManager()
            val provider =
                StructureDefinitionModelInfoProvider.register(
                    modelManager,
                    loaded,
                    settings = settings,
                    // Only a core package asked for itself gets a generated FHIR model: an IG
                    // built on one would not load with the published FHIR model
                    generateFhirModel = target.isFhirCore(),
                )
            // Ahead of the generating provider, so that a dependency's published model is the one
            // the IG's model builds on
            modelManager.modelInfoLoader.registerModelInfoProvider(
                NpmModelInfoProvider(
                    loaded.toMutableList(),
                    LibraryLoader(target.fhirVersion()),
                    NoLogging,
                ),
                true,
            )
            val model =
                provider.modelForPackage(target.name(), target.version())
                    ?: run {
                        provider.warnings.forEach { err.println("warning: $it") }
                        err.println("${target.name()} has no ImplementationGuide resource")
                        return 1
                    }
            val (libraryName, library) = library(provider, target, model.name!!)

            val directory = output.value(options)
            directory.mkdirs()
            val modelFile = File(directory, "${model.name}-ModelInfo.xml")
            val libraryFile = File(directory, "$libraryName.cql")
            modelFile.writeText(indented(writeModelInfoXml(model)))
            libraryFile.writeText(library)
            provider.warnings.forEach { err.println("warning: $it") }
            out.println("Wrote ${model.name} ${model.version} to $modelFile and $libraryFile")
            0
        } catch (e: Exception) {
            err.println("error: ${e.message ?: e.javaClass.name}")
            1
        } finally {
            loader?.close()
        }
    }

    /**
     * The library to write with the model, by name: FHIRHelpers for a FHIR core package, else the
     * IG's Common library.
     */
    private fun library(
        provider: StructureDefinitionModelInfoProvider,
        target: NpmPackage,
        modelName: String,
    ): Pair<String, String> =
        if (target.isFhirCore()) {
            "FHIRHelpers" to provider.fhirHelpersForPackage(target.name())!!
        } else {
            "${modelName}Common" to
                provider.commonLibraryForPackage(target.name(), target.version())!!
        }

    /** [xml] indented, as published model infos are, so that versions diff line by line. */
    private fun indented(xml: String): String {
        val transformer = TransformerFactory.newInstance().newTransformer()
        transformer.setOutputProperty(OutputKeys.INDENT, "yes")
        transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "4")
        val writer = StringWriter()
        transformer.transform(StreamSource(StringReader(xml)), StreamResult(writer))
        return writer.toString()
    }
}

/**
 * Loads packages from the command line and the packages they depend on. A package folder is read
 * from a temporary copy, without the index a previous run left, so its index is built afresh and
 * nothing is written to it; [close] deletes the copies.
 */
private class PackageLoader(
    private val cache: FilesystemPackageCacheManager,
    private val err: PrintStream,
) : AutoCloseable {
    private val copies = ArrayList<File>()

    /**
     * The packages [specs] name, then the packages they depend on. A version named in [specs] is
     * used in place of the one a package depends on, with a warning.
     */
    fun load(specs: List<String>): List<NpmPackage> {
        val loaded = LinkedHashMap<String, NpmPackage>()
        for (spec in specs) {
            val npm = load(spec)
            val existing = loaded.putIfAbsent(npm.name(), npm)
            require(existing == null || existing.version() == npm.version()) {
                "${npm.name()} is given as both ${existing!!.version()} and ${npm.version()}"
            }
        }
        val pending = ArrayDeque(loaded.values)
        while (pending.isNotEmpty()) {
            val npm = pending.removeFirst()
            for (dependency in npm.dependencies()) {
                val (id, version) = idAndVersion(dependency)
                val existing = loaded[id]
                if (existing == null) {
                    val loadedDependency = cache.loadPackage(id, version)
                    loaded[id] = loadedDependency
                    pending.add(loadedDependency)
                } else if (version != null && version != existing.version()) {
                    err.println(
                        "warning: ${npm.name()}#${npm.version()} depends on $dependency; " +
                            "using ${existing.version()}"
                    )
                }
            }
        }
        return loaded.values.toList()
    }

    private fun load(spec: String): NpmPackage {
        val folder = File(spec)
        if (!folder.isDirectory) {
            val (id, version) = idAndVersion(spec)
            return cache.loadPackage(id, version)
        }
        val copy = Files.createTempDirectory("modelinfo-package").toFile()
        copies.add(copy)
        folder.copyRecursively(copy, overwrite = true)
        copy.walk().filter { it.name == ".index.json" }.forEach { it.delete() }
        return NpmPackage.fromFolder(copy.path)
    }

    private fun idAndVersion(spec: String): Pair<String, String?> =
        spec.split('#', limit = 2).let { it[0] to it.getOrNull(1) }

    override fun close() {
        copies.forEach { it.deleteRecursively() }
    }
}

/** Leaves out the package manager's progress messages, which the command doesn't report. */
private object NoLogging : ILoggingService {
    override fun logMessage(message: String?) = Unit

    override fun logDebugMessage(category: ILoggingService.LogCategory?, message: String?) = Unit

    @Deprecated("Deprecated in FHIR core") override fun isDebugLogging(): Boolean = false
}
