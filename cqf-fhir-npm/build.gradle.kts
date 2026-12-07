plugins {
    id("cql.fhir-conventions")
    id("cql.fhir-package-cache-conventions")
}

dependencies {
    implementation(project(":cql-to-elm"))
    implementation(project(":cqf-fhir"))
    implementation(project(":modelinfo-fhir"))
    implementation(libs.gson)
    implementation(libs.apache.commons.compress)
    // HAPI's worker context, used to generate snapshots, needs it at run time but doesn't declare
    // it
    runtimeOnly(libs.apache.commons.collections4)

    testImplementation(project(":quick"))
    testImplementation(project(":ucum"))
}
