package cqf

/**
 * A known linked build that can be included as a composite build.
 *
 * @param slug GitHub repo slug (e.g. "cqframework/cqf-fhir-api")
 * @param propertyKey the key in local.properties that holds the path to the local checkout
 * @param buildRoot subdirectory within the repo containing settings.gradle.kts (empty for root)
 * @param substitutions map of Maven module coordinate to Gradle project path. All consumed modules
 *   must be listed — providing any explicit substitution disables Gradle's automatic substitution
 *   for the entire included build.
 */
data class LinkedBuild(
    val slug: String,
    val propertyKey: String,
    val buildRoot: String = "",
    val substitutions: Map<String, String> = emptyMap(),
)

/** Registry of all known linked builds. Add new repos here. */
object LinkedBuildRegistry {

    private val CQF_FHIR_KMP =
        LinkedBuild(
            slug = "cqframework/cqf-fhir-api",
            propertyKey = "cqf.fhir.api.path",
            buildRoot = "",
            substitutions = mapOf("org.cqframework:cqf-fhir-api" to ":"),
        )

    val builds: List<LinkedBuild> = listOf(CQF_FHIR_KMP)

    /** Lookup by repo slug. */
    fun forSlug(slug: String): LinkedBuild? = builds.find { it.slug == slug }

    /** Lookup by property key. */
    fun forProperty(key: String): LinkedBuild? = builds.find { it.propertyKey == key }
}
