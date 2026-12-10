package org.opencds.cqf.cql.engine.execution

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.ModelManager

internal class StateContextTest {
    private fun newState(): State {
        val environment = Environment(LibraryManager(ModelManager()))
        return State(environment)
    }

    @Test
    fun exitContextRestoresOuterValue() {
        val state = newState()

        val outer = state.enterContext("Patient", "a")
        val inner = state.enterContext("Patient", "b")
        assertEquals("Patient", state.getCurrentContext())
        assertEquals("b", state.currentContextValue)

        state.exitContext(inner)
        assertEquals("a", state.currentContextValue)

        state.exitContext(outer)
        assertNull(state.getCurrentContext())
        assertNull(state.currentContextValue)
    }

    @Test
    fun inheritedValueUsesStackNotStaleMapEntry() {
        val state = newState()

        val outer = state.enterContext("Patient", "a")
        val inner = state.enterContext("Patient", "b")
        state.exitContext(inner)

        assertEquals("a", state.inheritedContextValue("Patient"))
        state.exitContext(outer)
    }

    @Suppress("DEPRECATION")
    @Test
    fun enterContextInheritsValueSetWithSetContextValue() {
        val state = newState()
        state.setContextValue("Patient", "p1")

        val entered = state.enterContext("Patient")
        assertEquals("p1", state.currentContextValue)
        assertEquals("p1", state.contextValues["Patient"])

        state.exitContext(entered)
        assertEquals("p1", state.contextValues["Patient"])
    }

    @Test
    fun exitContextRestoresContextValuesEntry() {
        val state = newState()

        val outer = state.enterContext("Patient", "a")
        val inner = state.enterContext("Patient", "b")
        assertEquals("b", state.contextValues["Patient"])

        state.exitContext(inner)
        assertEquals("a", state.contextValues["Patient"])
        state.exitContext(outer)
    }

    @Test
    fun exitContextRemovesValueTheNestedContextIntroduced() {
        val state = newState()

        val unfiltered = state.enterContext("Unfiltered", null)
        val patient = state.enterContext("Patient", "b")
        state.exitContext(patient)

        assertFalse(state.contextValues.containsKey("Patient"))
        assertNull(state.inheritedContextValue("Patient"))
        state.exitContext(unfiltered)
    }

    @Test
    fun relatedContextKeepsEnclosingCachedResults() {
        val state = newState()
        val outer = state.enterContext("Patient", "a")
        state.cache.cacheExpression(null, "Outer", null)

        val inner = state.enterContext("Patient", "b")
        assertFalse(state.cache.isExpressionCached(null, "Outer"))
        state.cache.cacheExpression(null, "Inner", null)
        state.exitContext(inner)

        assertTrue(state.cache.isExpressionCached(null, "Outer"))
        assertFalse(state.cache.isExpressionCached(null, "Inner"))

        // The next definition in the enclosing context keeps the cache
        val define = state.enterContext("Patient")
        assertEquals("a", state.currentContextValue)
        assertTrue(state.cache.isExpressionCached(null, "Outer"))
        state.exitContext(define)
        state.exitContext(outer)
    }

    @Test
    fun contextWithoutValueKeepsCachedResults() {
        val state = newState()
        val patient = state.enterContext("Patient", "a")
        state.cache.cacheExpression(null, "PatientDefine", null)

        val unfiltered = state.enterContext("Unfiltered")
        assertTrue(state.cache.isExpressionCached(null, "PatientDefine"))
        assertFalse(state.contextValues.containsKey("Unfiltered"))
        assertNull(state.currentContextValue)

        state.exitContext(unfiltered)
        state.exitContext(patient)
    }

    @Test
    fun enterContextWithNullContextFromJavaReturnsFalse() {
        val state = newState()
        val method = State::class.java.getMethod("enterContext", String::class.java)

        assertEquals(false, method.invoke(state, null))
        assertNull(state.getCurrentContext())
    }

    @Test
    fun activationFramesKeepTheirOwnContextValue() {
        val state = newState()
        val outer = state.enterContext("Patient", "a")
        state.pushActivationFrame(null, "Patient")

        val inner = state.enterContext("Patient", "b")
        state.pushActivationFrame(null)
        val staleMap = mapOf("Patient" to "stale")

        assertEquals("Patient" to "b", state.stack.first().context(staleMap))
        assertEquals("Patient" to "a", state.stack.elementAt(1).context(staleMap))

        state.popActivationFrame()
        state.exitContext(inner)
        state.popActivationFrame()
        state.exitContext(outer)
    }
}
