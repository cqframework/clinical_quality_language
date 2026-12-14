import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl

plugins { id("cql.kotlin-multiplatform-conventions") }

kotlin {
    js { outputModuleName = "modelinfo-fhir" }

    @OptIn(ExperimentalWasmDsl::class) wasmJs { outputModuleName = "modelinfo-fhir" }

    sourceSets {
        commonMain { dependencies { api(project(":cql")) } }

        jvmTest {
            dependencies {
                implementation(project(":cql-to-elm"))
                implementation(project(":quick"))
                implementation(project(":engine-fhir"))
                implementation(project.dependencies.platform(libs.hapi.fhir.bom))
                implementation(libs.hapi.fhir.structures.r4)
            }
        }
    }
}
