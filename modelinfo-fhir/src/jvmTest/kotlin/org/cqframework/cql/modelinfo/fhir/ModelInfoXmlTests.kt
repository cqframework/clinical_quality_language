package org.cqframework.cql.modelinfo.fhir

import org.hl7.elm_modelinfo.r1.ClassInfo
import org.hl7.elm_modelinfo.r1.serializing.parseModelInfoXml
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

internal class ModelInfoXmlTests {
    @Test
    fun generatedModelRoundTrips() {
        val model = usCoreBuilder().build()
        val parsed = parseModelInfoXml(writeModelInfoXml(model))
        assertEquals(model.name, parsed.name)
        assertEquals(model.version, parsed.version)
        assertEquals(
            model.requiredModelInfo.map { it.name },
            parsed.requiredModelInfo.map { it.name },
        )
        fun describe(info: org.hl7.elm_modelinfo.r1.ModelInfo) =
            info.typeInfo.filterIsInstance<ClassInfo>().associate { c ->
                c.name to c.element.map { "${it.name}:${ElementType.of(it, info.name!!)}" }
            }
        assertEquals(describe(model), describe(parsed))
    }
}
