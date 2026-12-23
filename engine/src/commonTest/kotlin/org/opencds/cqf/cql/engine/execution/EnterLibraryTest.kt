package org.opencds.cqf.cql.engine.execution

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.io.Source
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.LibrarySourceProvider
import org.cqframework.cql.cql2elm.ModelManager
import org.cqframework.cql.cql2elm.utils.asSource
import org.hl7.cql.model.SystemModelInfoProvider
import org.hl7.elm.r1.IncludeDef
import org.hl7.elm.r1.Library
import org.hl7.elm.r1.VersionedIdentifier

/**
 * [State.enterLibrary] runs on every cross-library call, and a [Library]'s `hashCode` covers the
 * whole library, so entering a library must not hash the calling library.
 *
 * This test is in `commonTest` because the targets differ here: the JVM's identity map never calls
 * a key's `hashCode`, while the identity map on JS and Wasm does.
 */
internal class EnterLibraryTest {

    private class CountingLibrary : Library() {
        var hashCodeCalls = 0

        override fun hashCode(): Int {
            hashCodeCalls++
            return super.hashCode()
        }

        // detekt asks for equals wherever hashCode is overridden.
        override fun equals(other: Any?): Boolean = super.equals(other)
    }

    private val librarySourceProvider =
        object : LibrarySourceProvider {
            override fun getLibrarySource(libraryIdentifier: VersionedIdentifier): Source? {
                return when (libraryIdentifier.id) {
                    "Included" ->
                        """
                            library Included

                            define x: 1
                        """
                            .trimIndent()
                            .asSource()
                    else -> null
                }
            }
        }

    @Test
    fun enteringALibraryDoesNotHashTheCallingLibrary() {
        val modelManager = ModelManager()
        modelManager.modelInfoLoader.registerModelInfoProvider(SystemModelInfoProvider())
        val libraryManager = LibraryManager(modelManager)
        libraryManager.librarySourceLoader.registerProvider(librarySourceProvider)

        val callingLibrary =
            CountingLibrary().apply {
                identifier = VersionedIdentifier().apply { id = "Calling" }
                includes =
                    Library.Includes().apply {
                        def =
                            mutableListOf(
                                IncludeDef().apply {
                                    localIdentifier = "Included"
                                    path = "Included"
                                }
                            )
                    }
            }
        val state = State(Environment(libraryManager))
        state.init(callingLibrary)

        repeat(3) {
            val enteredLibrary = state.enterLibrary("Included")
            assertEquals("Included", state.getCurrentLibrary()!!.identifier!!.id)
            state.exitLibrary(enteredLibrary)
            assertEquals("Calling", state.getCurrentLibrary()!!.identifier!!.id)
        }

        assertEquals(0, callingLibrary.hashCodeCalls)
    }
}
