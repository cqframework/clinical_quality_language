pluginManagement { includeBuild("linked-builds") }

includeBuild("build-logic")

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version ("1.0.0")
    id("cqf.linked-builds")
}

rootProject.name = "cql-all"

include(
    "cql-bom",
    "cqf-fhir",
    "cqf-fhir-npm",
    "cql",
    "docs",
    "elm",
    "shared",
    "engine",
    "engine-fhir",
    "qdm",
    "quick",
    "cql-to-elm",
    "cql-to-elm-cli",
    "modelinfo-fhir",
    "elm-fhir",
    "ucum",
    "tools:rewrite",
    "tools:cql-formatter",
    "tools:cql-parsetree",
    "tools:xsd-to-modelinfo",
    "npm-cql",
    "playground",
)
