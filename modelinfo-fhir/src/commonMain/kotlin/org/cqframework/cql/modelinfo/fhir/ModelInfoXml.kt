package org.cqframework.cql.modelinfo.fhir

import org.cqframework.cql.shared.QName
import org.cqframework.cql.shared.serializing.toXmlString
import org.hl7.elm_modelinfo.r1.ModelInfo
import org.hl7.elm_modelinfo.r1.toXmlElement

private const val MODELINFO_NAMESPACE = "urn:hl7-org:elm-modelinfo:r1"

/** [modelInfo] as a model info XML document, as published model infos are written. */
fun writeModelInfoXml(modelInfo: ModelInfo): String {
    val namespaces = mutableMapOf<String, String>()
    val element =
        modelInfo.toXmlElement(
            QName(MODELINFO_NAMESPACE, "modelInfo", ""),
            false,
            namespaces,
            mapOf(
                "" to MODELINFO_NAMESPACE,
                "xsi" to "http://www.w3.org/2001/XMLSchema-instance",
                "xs" to "http://www.w3.org/2001/XMLSchema",
            ),
        )
    return toXmlString(element, namespaces)
}
