// For projects whose tests install packages into the shared FHIR package cache (~/.fhir/packages).
// Their test tasks run one at a time, so that two processes don't install the same package at
// once: on a fresh machine, as in CI, both would download hl7.fhir.r4.core, and on Windows one
// fails to clean up the other's files.
val fhirPackageCache =
    gradle.sharedServices.registerIfAbsent("fhirPackageCache", FhirPackageCache::class) {
        maxParallelUsages = 1
    }

tasks.withType<Test>().configureEach { usesService(fhirPackageCache) }
