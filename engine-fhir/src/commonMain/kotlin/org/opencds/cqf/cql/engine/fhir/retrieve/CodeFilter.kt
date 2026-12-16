package org.opencds.cqf.cql.engine.fhir.retrieve

import kotlin.jvm.JvmField
import org.opencds.cqf.cql.engine.runtime.Code

class CodeFilter(
    @JvmField val codePath: String?,
    @JvmField val codes: Iterable<Code?>?,
    @JvmField val valueSet: String?,
)
