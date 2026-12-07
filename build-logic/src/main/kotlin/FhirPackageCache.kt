import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters

/**
 * The FHIR package cache (`~/.fhir/packages`), which tests in more than one project install
 * packages into. HAPI's cache does not cope with two processes installing the same package at once,
 * so the tasks that use it take turns: see `cql.fhir-package-cache-conventions`.
 */
abstract class FhirPackageCache : BuildService<BuildServiceParameters.None>
