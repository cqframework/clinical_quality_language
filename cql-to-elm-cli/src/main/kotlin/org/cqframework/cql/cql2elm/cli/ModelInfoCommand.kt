package org.cqframework.cql.cql2elm.cli

import java.io.File
import java.io.PrintStream
import java.io.StringReader
import java.io.StringWriter
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.stream.StreamResult
import javax.xml.transform.stream.StreamSource
import joptsimple.OptionException
import joptsimple.OptionParser
import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.modelinfo.fhir.ModelInfoSettings
import org.cqframework.cql.modelinfo.fhir.writeModelInfoXml
import org.cqframework.fhir.npm.StructureDefinitionModelInfoProvider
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
 * package folder (one holding `package/package.json`). The packages they depend on are loaded from
 * the cache. Settings are found in any of the packages, or given as files with `--settings`.
 */
object ModelInfoCommand {
    const val NAME = "modelinfo"
    private const val FHIR_CANONICAL = "http://hl7.org/fhir"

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
        val usePublished =
            parser.accepts(
                "use-published",
                "Use the model and Common library the IG publishes, if it does, instead of generating them",
            )
        val output =
            parser
                .accepts("output", "The folder to write the model info and Common library to")
                .withRequiredArg()
                .ofType(File::class.java)
                .required()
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

        val loader = PackageLoader()
        val target = loader.load(ig.value(options))
        extra.values(options).forEach { loader.load(it) }
        val settings =
            settingsFiles.values(options).map {
                ModelInfoSettings.fromParametersJson(it.readText())
            }

        val provider =
            StructureDefinitionModelInfoProvider.register(
                ModelManager(),
                loader.loaded.values.toList(),
                settings = settings,
                usePublished = options.has(usePublished),
            )
        val model =
            provider.modelForPackage(target.name())
                ?: run {
                    err.println("${target.name()} has no ImplementationGuide resource")
                    return 1
                }
        val (libraryName, library) = library(provider, target, model.name!!, err) ?: return 1

        val directory = output.value(options)
        directory.mkdirs()
        val modelFile = File(directory, "${model.name}-ModelInfo.xml")
        val libraryFile = File(directory, "$libraryName.cql")
        modelFile.writeText(indented(writeModelInfoXml(model)))
        libraryFile.writeText(library)
        provider.warnings.forEach { err.println("warning: $it") }
        out.println("Wrote ${model.name} ${model.version} to $modelFile and $libraryFile")
        return 0
    }

    /**
     * The library to write with the model, by name: FHIRHelpers for a FHIR core package, else the
     * IG's Common library. A published FHIR model has no generated FHIRHelpers.
     */
    private fun library(
        provider: StructureDefinitionModelInfoProvider,
        target: NpmPackage,
        modelName: String,
        err: PrintStream,
    ): Pair<String, String>? {
        if (target.canonical() != FHIR_CANONICAL) {
            return "${modelName}Common" to provider.commonLibraryForPackage(target.name())!!
        }
        return provider.fhirHelpersForPackage(target.name())?.let { "FHIRHelpers" to it }
            ?: null.also {
                err.println(
                    "${target.name()}'s model is published; leave out --use-published to " +
                        "generate it"
                )
            }
    }

    /** Loads packages, and the packages they depend on, from folders or the package cache. */
    private class PackageLoader {
        private val cache = FilesystemPackageCacheManager.Builder().build()
        val loaded = LinkedHashMap<String, NpmPackage>()

        /** A package folder (one holding `package/package.json`), or `id#version`. */
        fun load(spec: String): NpmPackage {
            val folder = File(spec)
            return load(
                if (folder.isDirectory) NpmPackage.fromFolder(folder.path)
                else {
                    val (id, version) = spec.split('#', limit = 2).let { it[0] to it.getOrNull(1) }
                    cache.loadPackage(id, version)
                }
            )
        }

        private fun load(npm: NpmPackage): NpmPackage {
            if (loaded.putIfAbsent(npm.name(), npm) == null) {
                for (dependency in npm.dependencies()) {
                    val (id, version) = dependency.split('#', limit = 2)
                    if (id !in loaded) load(cache.loadPackage(id, version))
                }
            }
            return npm
        }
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
