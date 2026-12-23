package org.opencds.cqf.fhir.instance.model.api

import org.cqframework.cql.cql2elm.model.Model
import org.opencds.cqf.cql.engine.runtime.ClassInstance

open class SimpleBase(open val cqlClassInstance: ClassInstance, open val model: Model) : IBase {
    override fun fhirType() = cqlClassInstance.type.getLocalPart()

    fun asBaseResource() = SimpleBaseResource(cqlClassInstance, model)
}

class SimpleBaseResource(cqlClassInstance: ClassInstance, model: Model) :
    SimpleBase(cqlClassInstance, model), IBaseResource {

    init {
        require(
            model
                .resolveTypeName(cqlClassInstance.type.getLocalPart())!!
                .isSubTypeOf(model.resolveTypeName("Resource")!!)
        )
    }

    override fun getMeta(): IBaseMetaType = TODO()
}
