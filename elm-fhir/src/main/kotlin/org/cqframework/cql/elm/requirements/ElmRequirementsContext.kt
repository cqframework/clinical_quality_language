package org.cqframework.cql.elm.requirements

import java.time.ZonedDateTime
import java.util.*
import javax.xml.namespace.QName
import org.cqframework.cql.cql2elm.CqlCompilerOptions
import org.cqframework.cql.cql2elm.LibraryManager
import org.cqframework.cql.cql2elm.TypeBuilder
import org.cqframework.cql.cql2elm.TypeResolver
import org.cqframework.cql.cql2elm.model.CompiledLibrary
import org.cqframework.cql.cql2elm.model.LibraryRef
import org.cqframework.cql.cql2elm.tracking.Trackable.resultType
import org.cqframework.cql.elm.IdObjectFactory
import org.hl7.cql.model.ClassType
import org.hl7.cql.model.DataType
import org.hl7.cql.model.ListType
import org.hl7.cql.model.NamespaceManager.Companion.getNamePart
import org.hl7.cql.model.NamespaceManager.Companion.getUriPart
import org.hl7.elm.r1.AliasRef
import org.hl7.elm.r1.Code
import org.hl7.elm.r1.CodeDef
import org.hl7.elm.r1.CodeRef
import org.hl7.elm.r1.CodeSystemDef
import org.hl7.elm.r1.CodeSystemRef
import org.hl7.elm.r1.Concept
import org.hl7.elm.r1.ConceptDef
import org.hl7.elm.r1.ConceptRef
import org.hl7.elm.r1.ContextDef
import org.hl7.elm.r1.Element
import org.hl7.elm.r1.Expression
import org.hl7.elm.r1.ExpressionDef
import org.hl7.elm.r1.ExpressionRef
import org.hl7.elm.r1.FunctionDef
import org.hl7.elm.r1.FunctionRef
import org.hl7.elm.r1.IncludeDef
import org.hl7.elm.r1.Library
import org.hl7.elm.r1.NamedTypeSpecifier
import org.hl7.elm.r1.Null
import org.hl7.elm.r1.OperandDef
import org.hl7.elm.r1.OperandRef
import org.hl7.elm.r1.ParameterDef
import org.hl7.elm.r1.ParameterRef
import org.hl7.elm.r1.Property
import org.hl7.elm.r1.Query
import org.hl7.elm.r1.QueryLetRef
import org.hl7.elm.r1.Retrieve
import org.hl7.elm.r1.UsingDef
import org.hl7.elm.r1.ValueSetDef
import org.hl7.elm.r1.ValueSetRef
import org.hl7.elm.r1.VersionedIdentifier
import org.opencds.cqf.cql.engine.runtime.Value

@Suppress("LargeClass", "ComplexCondition")
class ElmRequirementsContext(
    libraryManager: LibraryManager,
    options: CqlCompilerOptions?,
    visitor: ElmRequirementsVisitor,
    parameters: MutableMap<String, Value?>?,
    evaluationDateTime: ZonedDateTime?,
) {
    var options: CqlCompilerOptions?

    val libraryManager: LibraryManager

    val parameters: MutableMap<String, Value?>?

    val evaluationDateTime: ZonedDateTime?

    val typeResolver: TypeResolver

    private val typeBuilder: TypeBuilder?

    // Arbitrary starting point for generated local Ids.
    // If the input ELM does not have local Ids, some of the optimization
    // outputs require references to be established between ELM nodes,
    // so local ids are generated if not present in those cases.
    private var nextLocalId = 10000

    fun generateLocalId(): String {
        nextLocalId++
        return "G${nextLocalId}"
    }

    private val expressionDefStack = Stack<ElmExpressionDefContext>()

    fun enterExpressionDef(expressionDef: ExpressionDef) {
        val expressionDefContext =
            ElmExpressionDefContext(this.currentLibraryIdentifier, expressionDef)
        expressionDefStack.push(expressionDefContext)
    }

    @Suppress("NestedBlockDepth")
    fun exitExpressionDef(inferredRequirements: ElmRequirement?) {
        if (inferredRequirements is ElmExpressionRequirement) {
            if (inferredRequirements.selectivity == null) {
                inferredRequirements.determineSelectivity()
            }
            // A query requirement will already have been reported
            if (
                !(inferredRequirements is ElmQueryRequirement) &&
                    inferredRequirements.selectivity != null
            ) {
                reportSelectivity(inferredRequirements.selectivity)
            }
        }

        require(!expressionDefStack.empty()) { "Not in an expressionDef context" }
        val expressionDefContext = expressionDefStack.pop()
        val ed = expressionDefContext.expressionDef
        reportExpressionDef(ed)
        this._reportedRequirements[ed] = expressionDefContext.reportedRequirements
        this._inferredRequirements[ed] = inferredRequirements

        // If the expression has more than one selectivity, no selectivity can be TOTAL
        // If there is only one selectivity and coverage has not otherwise been determined, it is
        // TOTAL
        val selectivities = this._selectivity[ed]
        if (selectivities != null) {
            for (selectivity in selectivities) {
                if (selectivity.coverage == null) {
                    if (selectivities.size == 1) {
                        selectivity.coverage = ElmQuerySelectivity.Coverage.TOTAL
                    } else {
                        selectivity.coverage = ElmQuerySelectivity.Coverage.PARTIAL
                    }
                } else if (selectivity.coverage == ElmQuerySelectivity.Coverage.TOTAL) {
                    if (selectivities.size > 1) {
                        selectivity.coverage = ElmQuerySelectivity.Coverage.PARTIAL
                    }
                }
            }
        }
    }

    val currentExpressionDefContext: ElmExpressionDefContext?
        get() {
            require(!expressionDefStack.empty()) { "Expression definition is not in progress" }
            return expressionDefStack.peek()
        }

    fun inExpressionDefContext(): Boolean {
        return !expressionDefStack.empty()
    }

    private val pertinenceContextStack: MutableList<ElmPertinenceContext?> =
        ArrayList<ElmPertinenceContext?>()

    fun enterPertinenceContext(expressionDef: ExpressionDef): Boolean {
        val pertinenceContext = ElmPertinenceContext(expressionDef)
        if (pertinenceContext.checkPertinenceTag()) {
            pertinenceContextStack.add(0, pertinenceContext)
            return true
        }
        return false
    }

    fun peekPertinenceContext(): ElmPertinenceContext? {
        var context: ElmPertinenceContext? = null
        for (c in pertinenceContextStack) {
            context = c
        }
        return context
    }

    fun exitPertinenceContext() {
        if (pertinenceContextStack.isNotEmpty()) {
            pertinenceContextStack.removeAt(0)
        }
    }

    /*
    Reported requirements are collected during the traversal, reported at query boundaries, or at retrieves
    that are outside of a query scope.
    These are collected by the ElmExpressionDefContext as expression defs are visited, and reported to the context after
    the visit is complete
     */
    private val _reportedRequirements: MutableMap<ExpressionDef, ElmRequirements> = mutableMapOf()

    fun getReportedRequirements(): Collection<ElmRequirements> {
        return _reportedRequirements.values
    }

    fun getReportedRequirements(ed: ExpressionDef?): ElmRequirements? {
        return _reportedRequirements[ed]
    }

    /*
    Inferred requirements are the result of the traversal, the computed/inferred data requirements for an expression.
    These are calculated by the visit and reported to the context here after the visit is complete
     */
    private val _inferredRequirements: MutableMap<ExpressionDef, ElmRequirement?> = mutableMapOf()

    fun getInferredRequirements(): Collection<ElmRequirement> {
        return _inferredRequirements.values.filterNotNull()
    }

    fun getInferredRequirements(ed: ExpressionDef): ElmRequirement? {
        return _inferredRequirements[ed]
    }

    private val _selectivity: MutableMap<ExpressionDef, MutableList<ElmQuerySelectivity>> =
        mutableMapOf()

    fun getSelectivity(): Map<ExpressionDef, List<ElmQuerySelectivity>> {
        return _selectivity
    }

    @Suppress("ComplexCondition")
    private fun reportSelectivity(selectivity: ElmQuerySelectivity?) {
        if (
            options != null &&
                options!!.analyzeDataRequirements &&
                options!!.reportSelectivity &&
                selectivity != null &&
                selectivity.isValid() &&
                inExpressionDefContext()
        ) {
            var selectivities: MutableList<ElmQuerySelectivity>? =
                _selectivity.get(currentExpressionDefContext!!.expressionDef)
            if (selectivities == null) {
                selectivities = mutableListOf()
                _selectivity.put(currentExpressionDefContext!!.expressionDef, selectivities)
            }
            if (!selectivities.contains(selectivity)) {
                selectivities.add(selectivity)
            }
        }
    }

    private val libraryStack = Stack<VersionedIdentifier?>()

    fun enterLibrary(libraryIdentifier: VersionedIdentifier) {
        libraryStack.push(libraryIdentifier)
    }

    fun exitLibrary() {
        libraryStack.pop()
    }

    val currentLibraryIdentifier: VersionedIdentifier
        get() {
            require(!libraryStack.empty()) { "Not in a library context" }

            return libraryStack.peek()!!
        }

    /*
    Prepares a library visit if necessary (i.e. localLibraryName is not null) and returns the associated translated
    library. If there is no localLibraryName, returns the current library.
     */
    private fun prepareLibraryVisit(
        libraryIdentifier: VersionedIdentifier,
        localLibraryName: String?,
    ): CompiledLibrary {
        var targetLibrary = resolveLibrary(libraryIdentifier)
        if (localLibraryName != null) {
            val includeDef = targetLibrary.resolveIncludeRef(localLibraryName)!!
            if (!visited.contains(includeDef)) {
                visitor.visitElement(includeDef, this)
            }
            targetLibrary = resolveLibraryFromIncludeDef(includeDef)
            enterLibrary(targetLibrary.identifier!!)
        }
        return targetLibrary
    }

    private fun unprepareLibraryVisit(localLibraryName: String?) {
        if (localLibraryName != null) {
            exitLibrary()
        }
    }

    fun enterQueryContext(query: Query) {
        this.currentExpressionDefContext!!.enterQueryContext(query)
    }

    fun exitQueryContext(): ElmQueryContext? {
        return this.currentExpressionDefContext!!.exitQueryContext()
    }

    val currentQueryContext: ElmQueryContext
        get() = this.currentExpressionDefContext!!.currentQueryContext!!

    fun inQueryContext(): Boolean {
        return this.currentExpressionDefContext!!.inQueryContext()
    }

    fun resolveAlias(aliasName: String?): ElmQueryAliasContext {
        return this.currentExpressionDefContext!!.resolveAlias(aliasName)
    }

    fun resolveLet(letName: String?): ElmQueryLetContext {
        return this.currentExpressionDefContext!!.resolveLet(letName)
    }

    private val visited: MutableSet<Element> = LinkedHashSet<Element>()

    val requirements: ElmRequirements

    val visitor: ElmRequirementsVisitor

    private fun isDefinition(elm: Element?): Boolean {
        return elm is Library ||
            elm is UsingDef ||
            elm is IncludeDef ||
            elm is CodeSystemDef ||
            elm is ValueSetDef ||
            elm is CodeDef ||
            elm is ConceptDef ||
            elm is ParameterDef ||
            elm is ContextDef ||
            elm is ExpressionDef
    }

    private fun reportRequirement(requirement: ElmRequirement) {
        if (isDefinition(requirement.element)) {
            visited.add(requirement.element)
            requirements.reportRequirement(requirement)
        } else {
            if (expressionDefStack.empty()) {
                requirements.reportRequirement(requirement)
            } else {
                expressionDefStack.peek().reportRequirement(requirement)
            }
        }
    }

    private fun reportRequirement(element: Element) {
        reportRequirement(ElmRequirement(this.currentLibraryIdentifier, element))
    }

    fun reportUsingDef(usingDef: UsingDef) {
        reportRequirement(usingDef)
    }

    fun reportIncludeDef(includeDef: IncludeDef) {
        reportRequirement(includeDef)
    }

    fun reportContextDef(contextDef: ContextDef) {
        reportRequirement(contextDef)
    }

    fun reportCodeDef(codeDef: CodeDef) {
        reportRequirement(codeDef)
    }

    fun reportCodeSystemDef(codeSystemDef: CodeSystemDef) {
        reportRequirement(codeSystemDef)
    }

    fun reportConceptDef(conceptDef: ConceptDef) {
        reportRequirement(conceptDef)
    }

    fun reportParameterDef(parameterDef: ParameterDef) {
        reportRequirement(parameterDef)
    }

    fun reportValueSetDef(valueSetDef: ValueSetDef) {
        reportRequirement(valueSetDef)
    }

    fun reportExpressionDef(expressionDef: ExpressionDef) {
        if (expressionDef !is FunctionDef) {
            reportRequirement(expressionDef)
        }
    }

    fun reportFunctionDef(functionDef: FunctionDef) {
        reportRequirement(functionDef)
    }

    fun reportCodeRef(codeRef: CodeRef) {
        val targetLibrary = prepareLibraryVisit(this.currentLibraryIdentifier, codeRef.libraryName)
        try {
            val cd = targetLibrary.resolveCodeRef(codeRef.name!!)!!
            if (!visited.contains(cd)) {
                visitor.visitElement(cd, this)
            }
        } finally {
            unprepareLibraryVisit(codeRef.libraryName)
        }
    }

    fun reportCodeSystemRef(codeSystemRef: CodeSystemRef) {
        val targetLibrary =
            prepareLibraryVisit(this.currentLibraryIdentifier, codeSystemRef.libraryName)
        try {
            val csd = targetLibrary.resolveCodeSystemRef(codeSystemRef.name!!)!!
            if (!visited.contains(csd)) {
                visitor.visitElement(csd, this)
            }
        } finally {
            unprepareLibraryVisit(codeSystemRef.libraryName)
        }
    }

    fun reportConceptRef(conceptRef: ConceptRef) {
        val targetLibrary =
            prepareLibraryVisit(this.currentLibraryIdentifier, conceptRef.libraryName)
        try {
            val cd = targetLibrary.resolveConceptRef(conceptRef.name!!)!!
            if (!visited.contains(cd)) {
                visitor.visitElement(cd, this)
            }
        } finally {
            unprepareLibraryVisit(conceptRef.libraryName)
        }
    }

    fun reportParameterRef(parameterRef: ParameterRef) {
        val targetLibrary =
            prepareLibraryVisit(this.currentLibraryIdentifier, parameterRef.libraryName)
        try {
            val pd = targetLibrary.resolveParameterRef(parameterRef.name!!)!!
            if (!visited.contains(pd)) {
                visitor.visitElement(pd, this)
            }
        } finally {
            unprepareLibraryVisit(parameterRef.libraryName)
        }
    }

    fun reportValueSetRef(valueSetRef: ValueSetRef) {
        val targetLibrary =
            prepareLibraryVisit(this.currentLibraryIdentifier, valueSetRef.libraryName)
        try {
            val vsd = targetLibrary.resolveValueSetRef(valueSetRef.name!!)!!
            if (!visited.contains(vsd)) {
                visitor.visitElement(vsd, this)
            }
        } finally {
            unprepareLibraryVisit(valueSetRef.libraryName)
        }
    }

    fun reportExpressionRef(expressionRef: ExpressionRef): ElmRequirement? {
        val targetLibrary =
            prepareLibraryVisit(this.currentLibraryIdentifier, expressionRef.libraryName)
        try {
            val ed = targetLibrary.resolveExpressionRef(expressionRef.name!!)!!
            if (!visited.contains(ed)) {
                visitor.visitElement(ed, this)
            }
            val inferredRequirements = getInferredRequirements(ed)

            // Report data requirements for this expression def to the current context (that are not
            // already part of the
            // inferred requirements
            val reportedRequirements = getReportedRequirements(ed)
            if (reportedRequirements != null) {
                reportRequirements(reportedRequirements, inferredRequirements)
            }
            // Return the inferred requirements for the expression def
            return inferredRequirements
        } finally {
            unprepareLibraryVisit(expressionRef.libraryName)
        }
    }

    fun reportFunctionRef(functionRef: FunctionRef) {
        val targetLibrary =
            prepareLibraryVisit(this.currentLibraryIdentifier, functionRef.libraryName)
        try {
            var signature: MutableList<DataType>?
            signature = ArrayList<DataType>()
            for (ts in functionRef.signature) {
                signature.add(typeResolver.resolveTypeSpecifier(ts))
            }
            // Signature sizes will only be different in the case that the signature is not present
            // in the ELM, so needs
            // to be constructed
            if (signature.size != functionRef.operand.size) {
                for (e in functionRef.operand) {
                    val resultType = e.resultType
                    if (resultType != null) {
                        signature!!.add(resultType)
                    } else if (e.resultTypeName != null) {
                        signature!!.add(typeResolver.resolveTypeName(e.resultTypeName!!))
                    } else if (e.resultTypeSpecifier != null) {
                        signature!!.add(typeResolver.resolveTypeSpecifier(e.resultTypeSpecifier!!))
                    } else {
                        // Signature could not be constructed, fall back to reporting all function
                        // defs
                        signature = null
                        break
                    }
                }
            }

            val fds = targetLibrary.resolveFunctionRef(functionRef.name!!, signature)
            for (fd in fds) {
                if (!visited.contains(fd)) {
                    visitor.visitElement(fd, this)
                }
            }
        } finally {
            unprepareLibraryVisit(functionRef.libraryName)
        }
    }

    // --- Fluent/function inlining: bind a function's operands to the call-site arguments ---
    // When a terminology/date filter is expressed inside a (fluent) function that takes the value
    // set or interval as a parameter (the pattern used pervasively in HEDIS content), the filter
    // can only be attributed to a retrieve if the argument bound at the call site is propagated
    // into the function body. We do this by inlining the body of a resolvable, same-library
    // function at the call site, with a binding frame mapping each operand name to its argument.
    // One frame per active inlining. Besides the operand->argument bindings, each frame records the
    // library that was active at the call site (where the ARGUMENTS live) so that a bound argument
    // can be resolved in its own library even while the function BODY is being visited in the
    // (possibly different) library that defines the function.
    private class OperandFrame(
        val bindings: Map<String, Expression>,
        val callerLibrary: VersionedIdentifier,
    ) {
        // Operand names of THIS frame's function that were actually consumed (referenced or
        // forwarded) while visiting its body. Used after inlining to recover requirements from the
        // arguments of operands the body ignored, which the body visit alone would drop.
        val referencedOperands: MutableSet<String> = HashSet()
    }

    // The argument an operand binding ultimately resolves to, together with the library in which
    // that argument must be resolved (its call site's library), and the index of the frame that
    // bound it: the argument's own operand references belong to the frames below that one.
    class ResolvedBinding(
        val expression: Expression,
        val callerLibrary: VersionedIdentifier,
        internal val frameIndex: Int,
    )

    private val operandBindingStack = ArrayList<OperandFrame>()
    private val inliningFunctionDefs =
        Collections.newSetFromMap(IdentityHashMap<FunctionDef, Boolean>())

    // Memoizes whether a function is a terminology filter helper (see isTerminologyFilterHelper).
    private val terminologyFilterHelperCache = IdentityHashMap<FunctionDef, Boolean>()

    // The System terminology types whose presence as a function operand marks a terminology filter
    // helper. String is intentionally NOT included (too broad: many value-neutral helpers take
    // strings), even though TypeResolver.isTerminologyType treats it as terminology.
    private val terminologyOperandTypes: List<DataType> by lazy {
        listOf(
            typeResolver.resolveTypeName("System", "ValueSet"),
            typeResolver.resolveTypeName("System", "Code"),
            typeResolver.resolveTypeName("System", "Concept"),
            typeResolver.resolveTypeName("System", "CodeSystem"),
        )
    }

    private fun isTerminologyOperandType(dataType: DataType?): Boolean {
        if (dataType == null) return false
        val elementType = if (dataType is ListType) dataType.elementType else dataType
        return terminologyOperandTypes.any { elementType.isSubTypeOf(it) }
    }

    private fun operandDataType(operand: OperandDef): DataType? {
        return when {
            operand.operandTypeSpecifier != null ->
                typeResolver.resolveTypeSpecifier(operand.operandTypeSpecifier!!)
            operand.operandType != null -> typeResolver.resolveTypeName(operand.operandType!!)
            else -> operand.resultType
        }
    }

    // A function is eligible for cross-library inlining when it takes a terminology-typed operand
    // (value set / code / concept / code system). This captures value-set-parameter filter helpers,
    // INCLUDING every link of a delegation chain -- each link carries the terminology operand it
    // forwards, so composition is handled by the existing lazy inlining without having to follow
    // function references here. Value-neutral helpers (date/interval constructors, conversions,
    // plain-string helpers) are excluded and stay on the default path, so they cannot perturb
    // existing date/code filter inference.
    private fun isTerminologyFilterHelper(functionDef: FunctionDef): Boolean {
        return terminologyFilterHelperCache.getOrPut(functionDef) {
            functionDef.operand.any { isTerminologyOperandType(operandDataType(it)) }
        }
    }

    /**
     * Resolves the [FunctionDef] that a [FunctionRef] invokes, when it is safe to inline for
     * requirements inference: a single same-library match with a body and a matching operand count
     * that is not already being inlined (recursion guard). Returns null to fall back to the default
     * (opaque) handling, which keeps the result a safe superset.
     */
    @Suppress("CyclomaticComplexMethod", "ReturnCount")
    fun resolveInlinableFunctionDef(functionRef: FunctionRef): FunctionDef? {
        // Bound the inlining depth so deeply nested (or pathological) call chains cannot overflow
        // the stack; beyond the cap we fall back to the default handling (a safe superset).
        if (operandBindingStack.size >= MAX_INLINE_DEPTH) {
            return null
        }
        var signature: MutableList<DataType>? = ArrayList()
        for (ts in functionRef.signature) {
            signature!!.add(typeResolver.resolveTypeSpecifier(ts))
        }
        if (signature!!.size != functionRef.operand.size) {
            signature = ArrayList()
            for (e in functionRef.operand) {
                when {
                    e.resultType != null -> signature!!.add(e.resultType!!)
                    e.resultTypeName != null ->
                        signature!!.add(typeResolver.resolveTypeName(e.resultTypeName!!))
                    e.resultTypeSpecifier != null ->
                        signature!!.add(typeResolver.resolveTypeSpecifier(e.resultTypeSpecifier!!))
                    else -> {
                        signature = null
                        break
                    }
                }
            }
        }
        // Resolve the function in the library it is invoked against: the current library for a
        // local call, or the included library named by the FunctionRef for a cross-library call.
        val targetLibrary =
            prepareLibraryVisit(this.currentLibraryIdentifier, functionRef.libraryName)
        try {
            val fds = targetLibrary.resolveFunctionRef(functionRef.name!!, signature)
            val fd = fds.singleOrNull() ?: return null
            if (fd.expression == null) return null
            if (fd.operand.size != functionRef.operand.size) return null
            if (inliningFunctionDefs.contains(fd)) return null
            // Cross-library inlining is restricted to terminology filter helpers (see
            // isTerminologyFilterHelper); other included-library helpers are left opaque to keep
            // the analysis additive and avoid disturbing existing filter inference.
            if (functionRef.libraryName != null && !isTerminologyFilterHelper(fd)) return null
            return fd
        } finally {
            unprepareLibraryVisit(functionRef.libraryName)
        }
    }

    fun beginInlining(functionDef: FunctionDef, functionRef: FunctionRef) {
        // The arguments live in the current (call-site) library; capture it before switching.
        val callerLibrary = currentLibraryIdentifier
        // Enter the function's defining library for the body visit. For a local call this is a
        // no-op (libraryName is null); for a cross-library call it switches to the included library
        // so the body's own references resolve correctly.
        prepareLibraryVisit(callerLibrary, functionRef.libraryName)
        val bindings = HashMap<String, Expression>()
        for (i in functionDef.operand.indices) {
            val name = functionDef.operand[i].name
            val arg = functionRef.operand[i]
            if (name != null) {
                bindings[name] = arg
            }
        }
        inliningFunctionDefs.add(functionDef)
        operandBindingStack.add(OperandFrame(bindings, callerLibrary))
    }

    fun endInlining(functionDef: FunctionDef, functionRef: FunctionRef) {
        operandBindingStack.removeAt(operandBindingStack.size - 1)
        inliningFunctionDefs.remove(functionDef)
        unprepareLibraryVisit(functionRef.libraryName)
    }

    /**
     * Returns the call-site argument bound to the given function operand, if currently inlining.
     * Resolution is lexical: when a binding is itself a reference to an operand of the enclosing
     * function (nested inlining), it is resolved in the next frame down. The walk is bounded by the
     * stack depth and never returns an [OperandRef]. The argument returned can still refer to
     * operands, as `value.text` does when `outer(value)` calls `inner(value.text)`: those are the
     * caller's, so resolve the argument through [inCallerScope], or it would resolve to itself.
     */
    @Suppress("ReturnCount")
    fun resolveOperandBinding(name: String?): ResolvedBinding? {
        if (name == null || operandBindingStack.isEmpty()) return null
        var frameIndex = operandBindingStack.size - 1
        var currentName: String = name
        // Walk frames top-down. A name not present in a frame belongs to an enclosing scope -- this
        // happens when visiting a bound argument that references an operand of an OUTER inlined
        // function (the delegation/composition case) -- so we keep looking in lower frames. A
        // binding that is itself an OperandRef is a pass-through to the next frame down. The first
        // non-OperandRef binding found is the resolved argument, carrying its frame's call library.
        while (frameIndex >= 0) {
            val frame = operandBindingStack[frameIndex]
            val bound = frame.bindings[currentName]
            when {
                bound == null -> frameIndex -= 1
                bound is OperandRef -> {
                    // This operand forwards an outer operand; record it as referenced so its
                    // argument is not re-visited as an ignored one.
                    frame.referencedOperands.add(currentName)
                    currentName = bound.name ?: return null
                    frameIndex -= 1
                }
                else -> {
                    frame.referencedOperands.add(currentName)
                    return ResolvedBinding(bound, frame.callerLibrary, frameIndex)
                }
            }
        }
        return null
    }

    /**
     * Runs [block] where the argument of [binding] lives: in its call site's library, with the
     * frames from the one that bound it up hidden, so that its own operand references resolve to
     * the caller's bindings, not to the binding being resolved (#2041).
     */
    fun <T> inCallerScope(binding: ResolvedBinding, block: () -> T): T {
        val hidden =
            ArrayList(operandBindingStack.subList(binding.frameIndex, operandBindingStack.size))
        operandBindingStack.subList(binding.frameIndex, operandBindingStack.size).clear()
        enterLibrary(binding.callerLibrary)
        try {
            return block()
        } finally {
            exitLibrary()
            operandBindingStack.addAll(hidden)
        }
    }

    /**
     * Snapshot of the operand names the innermost active inlining has referenced so far. Read by
     * the visitor after visiting a function body (while that frame is still active) so it can
     * recover requirements from the arguments of operands the body ignored.
     */
    fun currentInliningReferencedOperands(): Set<String> {
        if (operandBindingStack.isEmpty()) return emptySet()
        return HashSet(operandBindingStack[operandBindingStack.size - 1].referencedOperands)
    }

    // Bound argument expressions currently being visited through operand resolution. A binding
    // that (directly or transitively) resolves back to an expression already in progress would
    // loop, so we guard against it. This covers the fallback (non-inlined) path, where an operand
    // passed as an argument to another function can resolve back to itself without growing the
    // inlining depth. On a cycle we fall back to the default (opaque) handling (a safe superset).
    private val operandResolutionStack =
        Collections.newSetFromMap(IdentityHashMap<Expression, Boolean>())

    /**
     * Marks [expression] as being resolved through an operand binding. Returns false if it is
     * already being resolved (a cycle); the caller then falls back to opaque handling rather than
     * recursing. Each successful call must be paired with [endOperandResolution].
     */
    fun beginOperandResolution(expression: Expression): Boolean {
        return operandResolutionStack.add(expression)
    }

    fun endOperandResolution(expression: Expression) {
        operandResolutionStack.remove(expression)
    }

    fun reportRetrieve(retrieve: Retrieve) {
        // Report the retrieve as an overall data requirement
        reportRequirement(retrieve)
        // Data Requirements analysis is done within the query processing
        /*
        ElmDataRequirement retrieveRequirement = new ElmDataRequirement(getCurrentLibraryIdentifier(), retrieve);
        if (!queryStack.empty()) {
            getCurrentQueryContext().reportRetrieve(retrieveRequirement);
        }
        else {
            reportRequirement(retrieveRequirement);
        }
        */
    }

    /*
    Report the requirements inferred from visit of an expression tree, typically an ExpressionDef
    Except do not report a requirement if it is present in the inferred requirements for the expression,
    or if it can be correlated with a data requirement in the current query context
    (The alternative is to calculate total requirements as part of the inference mechanism, but that
    complicates the inferencing calculations, as they would always have to be based on a collection
    of requirements, rather than the current focus of either a DataRequirement or a QueryRequirement)
     */
    @Suppress("CyclomaticComplexMethod")
    fun reportRequirements(requirement: ElmRequirement, inferredRequirements: ElmRequirement?) {
        when (requirement) {
            is ElmRequirements -> {
                for (childRequirement in requirement.getRequirements()) {
                    if (
                        inferredRequirements == null ||
                            !inferredRequirements.hasRequirement(childRequirement)
                    ) {
                        reportRequirement(childRequirement)
                    }
                }
            }

            is ElmQueryRequirement -> {
                if (requirement.selectivity != null) {
                    reportSelectivity(requirement.selectivity)
                }

                for (dataRequirement in requirement.getDataRequirements()) {
                    if (
                        inferredRequirements == null ||
                            !inferredRequirements.hasRequirement(dataRequirement)
                    ) {
                        reportRequirement(dataRequirement)
                    }
                }
            }

            is ElmDataRequirement -> {
                if (requirement.selectivity != null) {
                    reportSelectivity(requirement.selectivity)
                }

                reportRequirement(requirement)
            }

            is ElmOperatorRequirement -> {
                for (r in requirement.getRequirements()) {
                    if (inferredRequirements == null || !inferredRequirements.hasRequirement(r)) {
                        reportRequirements(r!!, inferredRequirements)
                    }
                }
            }

            else -> {
                reportRequirement(requirement)
            }
        }
    }

    private fun getType(expression: Expression?): QName? {
        if (expression != null) {
            if (expression.resultTypeName != null) {
                return expression.resultTypeName
            } else if (expression.resultTypeSpecifier is NamedTypeSpecifier) {
                return (expression.resultTypeSpecifier as NamedTypeSpecifier).name
            }
        }

        return null
    }

    private fun getProfiledType(type: DataType?): QName? {
        return typeResolver.dataTypeToProfileQName(type)
    }

    private val unboundDataRequirements: MutableMap<QName?, ElmDataRequirement?> =
        LinkedHashMap<QName?, ElmDataRequirement?>()

    init {
        this.libraryManager = libraryManager
        this.options = options
        this.typeResolver = TypeResolver(libraryManager)
        this.typeBuilder = TypeBuilder(IdObjectFactory(), this.libraryManager.modelManager)

        this.visitor = visitor
        this.requirements = ElmRequirements(VersionedIdentifier().withId("result"), Null())
        this.parameters = parameters
        this.evaluationDateTime = evaluationDateTime
    }

    private fun getDataRequirementForTypeName(
        typeName: QName,
        profiledTypeName: QName?,
    ): ElmDataRequirement? {
        var type: DataType? = null
        try {
            type = typeResolver.resolveTypeName(typeName)
        } catch (e: Exception) {
            // ignore an exception resolving the type, just don't attempt to build an unbound
            // requirement
            // We should only be building unbound requirements for retrievable types, so if we can't
            // determine
            // retrievability, ignore the requirement
        }

        if (type != null && type is ClassType && type.isRetrievable) {
            var requirement = unboundDataRequirements[profiledTypeName ?: typeName]
            if (requirement == null) {
                val retrieve = Retrieve()
                retrieve.dataType = typeName
                if (
                    profiledTypeName != null &&
                        profiledTypeName.namespaceURI != null &&
                        profiledTypeName.localPart != null
                ) {
                    retrieve.templateId =
                        profiledTypeName.namespaceURI + "/" + profiledTypeName.localPart
                } else if (typeName.namespaceURI != null && typeName.localPart != null) {
                    retrieve.templateId = typeName.namespaceURI + "/" + typeName.localPart
                }
                requirement = ElmDataRequirement(this.currentLibraryIdentifier, retrieve)
                unboundDataRequirements[typeName] = requirement
                reportRequirement(requirement)
            }

            return requirement
        }

        return null
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod", "ReturnCount")
    fun reportProperty(property: Property): ElmPropertyRequirement? {
        // If the property is accessed off a bound function operand (i.e. we are inlining a
        // function/fluent call), rewrite its source to the call-site argument so it resolves
        // against the correct query scope (e.g. observation.code -> O.code) rather than being
        // treated as an unbound property on the operand's type.
        if (property.source is OperandRef) {
            val resolved = resolveOperandBinding((property.source as OperandRef).name)
            if (resolved != null) {
                val rewritten = Property()
                rewritten.source = resolved.expression
                rewritten.scope = null
                rewritten.path = property.path
                rewritten.localId = property.localId
                rewritten.resultType = property.resultType
                rewritten.resultTypeName = property.resultTypeName
                rewritten.resultTypeSpecifier = property.resultTypeSpecifier
                // The argument lives in its call site's library and scope; resolve the rewritten
                // property there so its alias/query scope, its own operand references and its
                // attribution are correct even when the function body is being visited in a
                // different (included) library.
                return inCallerScope(resolved) { reportProperty(rewritten) }
            }
        }

        // if scope is specified, it's a reference to an alias in a current query context
        // if source is an AliasRef, it's a reference to an alias in a current query context
        // if source is a LetRef, it's a reference to a let in a current query context
        // if source is a Property, add the current property to a qualifier
        // Otherwise, report it as an unbound property reference to the type of source
        if (property.scope != null || property.source is AliasRef) {
            val aliasName =
                if (property.scope != null) property.scope else (property.source as AliasRef).name
            var aliasContext = this.currentQueryContext.resolveAlias(aliasName)
            var inCurrentScope = true
            if (aliasContext == null) {
                // This is a reference to an alias in an outer scope
                aliasContext = resolveAlias(aliasName)
                inCurrentScope = false
            }
            val propertyRequirement =
                ElmPropertyRequirement(
                    this.currentLibraryIdentifier,
                    property,
                    aliasContext.querySource,
                    inCurrentScope,
                )

            aliasContext.reportProperty(propertyRequirement)
            return propertyRequirement
        }

        if (
            property.source is ExpressionRef &&
                this.inExpressionDefContext() &&
                this.inQueryContext() &&
                (property.source as ExpressionRef)
                    .name
                    .equals(this.currentExpressionDefContext!!.expressionDef.context)
        ) {
            val aliasName = (property.source as ExpressionRef).name
            val aliasContext = this.currentQueryContext.resolveAlias(aliasName)
            if (aliasContext != null) {
                val propertyRequirement =
                    ElmPropertyRequirement(
                        this.currentLibraryIdentifier,
                        property,
                        aliasContext.querySource,
                        true,
                    )
                aliasContext.reportProperty(propertyRequirement)
                return propertyRequirement
            }
        }

        if (property.source is QueryLetRef) {
            val letName = (property.source as QueryLetRef).name
            var letContext = this.currentQueryContext.resolveLet(letName)
            var inCurrentScope = true
            if (letContext == null) {
                // This is a reference to a let definition in an outer scope
                letContext = resolveLet(letName)
                inCurrentScope = false
            }
            val propertyRequirement =
                ElmPropertyRequirement(
                    this.currentLibraryIdentifier,
                    property,
                    letContext.letClause,
                    inCurrentScope,
                )

            letContext.reportProperty(propertyRequirement)
            return propertyRequirement
        }

        if (property.source is Property) {
            val sourceProperty = property.source as Property?
            val qualifiedProperty = Property()
            qualifiedProperty.source = sourceProperty!!.source
            qualifiedProperty.scope = sourceProperty.scope
            qualifiedProperty.resultTypeName = property.resultTypeName
            qualifiedProperty.resultTypeSpecifier = property.resultTypeSpecifier
            qualifiedProperty.localId = sourceProperty.localId
            qualifiedProperty.path = sourceProperty.path + "." + property.path
            qualifiedProperty.resultType = property.resultType
            return reportProperty(qualifiedProperty)
        } else {
            val typeName = getType(property.source)
            if (typeName != null) {
                val sourceResultType = property.source?.resultType
                val requirement =
                    getDataRequirementForTypeName(typeName, getProfiledType(sourceResultType))
                if (requirement != null) {
                    val propertyRequirement =
                        ElmPropertyRequirement(
                            this.currentLibraryIdentifier,
                            property,
                            property.source!!,
                            false,
                        )
                    requirement.reportProperty(propertyRequirement)
                    return propertyRequirement
                }
            }
        }

        return null
    }

    fun toConcept(conceptDef: ElmRequirement): Concept {
        return toConcept(conceptDef.libraryIdentifier, conceptDef.element as ConceptDef)
    }

    fun toConcept(libraryIdentifier: VersionedIdentifier, conceptDef: ConceptDef): Concept {
        val concept = Concept()
        concept.display = conceptDef.display
        for (codeRef in conceptDef.code) {
            concept.code.add(toCode(resolveCodeRef(libraryIdentifier, codeRef)!!))
        }
        return concept
    }

    fun toCode(codeDef: CodeDef): Code {
        return Code()
            .withCode(codeDef.id)
            .withSystem(codeDef.codeSystem)
            .withDisplay(codeDef.display)
    }

    fun resolveCodeRef(codeRef: ElmRequirement): CodeDef? {
        return resolveCodeRef(codeRef.libraryIdentifier, codeRef.element as CodeRef)
    }

    fun resolveCodeRef(libraryIdentifier: VersionedIdentifier, codeRef: CodeRef): CodeDef? {
        // If the reference is to another library, resolve to that library
        if (codeRef.libraryName != null) {
            return resolveLibrary(libraryIdentifier, codeRef.libraryName!!)
                .resolveCodeRef(codeRef.name!!)
        }

        return resolveLibrary(libraryIdentifier).resolveCodeRef(codeRef.name!!)
    }

    fun resolveConceptRef(conceptRef: ElmRequirement): ConceptDef? {
        return resolveConceptRef(conceptRef.libraryIdentifier, conceptRef.element as ConceptRef)
    }

    fun resolveConceptRef(
        libraryIdentifier: VersionedIdentifier,
        conceptRef: ConceptRef,
    ): ConceptDef? {
        if (conceptRef.libraryName != null) {
            return resolveLibrary(libraryIdentifier, conceptRef.libraryName!!)
                .resolveConceptRef(conceptRef.name!!)
        }

        return resolveLibrary(libraryIdentifier).resolveConceptRef(conceptRef.name!!)
    }

    fun resolveCodeSystemRef(codeSystemRef: ElmRequirement): CodeSystemDef? {
        return resolveCodeSystemRef(
            codeSystemRef.libraryIdentifier,
            codeSystemRef.element as CodeSystemRef,
        )
    }

    fun resolveCodeSystemRef(
        libraryIdentifier: VersionedIdentifier,
        codeSystemRef: CodeSystemRef,
    ): CodeSystemDef? {
        if (codeSystemRef.libraryName != null) {
            return resolveLibrary(libraryIdentifier, codeSystemRef.libraryName!!)
                .resolveCodeSystemRef(codeSystemRef.name!!)
        }

        return resolveLibrary(libraryIdentifier).resolveCodeSystemRef(codeSystemRef.name!!)
    }

    fun resolveValueSetRef(valueSetRef: ElmRequirement): ValueSetDef? {
        return resolveValueSetRef(valueSetRef.libraryIdentifier, valueSetRef.element as ValueSetRef)
    }

    fun resolveValueSetRef(
        libraryIdentifier: VersionedIdentifier,
        valueSetRef: ValueSetRef,
    ): ValueSetDef? {
        if (valueSetRef.libraryName != null) {
            return resolveLibrary(libraryIdentifier, valueSetRef.libraryName!!)
                .resolveValueSetRef(valueSetRef.name!!)
        }

        return resolveLibrary(libraryIdentifier).resolveValueSetRef(valueSetRef.name!!)
    }

    fun resolveLibrary(libraryRef: ElmRequirement): CompiledLibrary {
        return resolveLibrary(
            libraryRef.libraryIdentifier,
            (libraryRef.element as LibraryRef).libraryName!!,
        )
    }

    fun resolveIncludeRef(
        libraryIdentifier: VersionedIdentifier,
        localLibraryName: String,
    ): IncludeDef? {
        val targetLibrary = resolveLibrary(libraryIdentifier)
        return targetLibrary.resolveIncludeRef(localLibraryName)
    }

    fun resolveLibrary(
        libraryIdentifier: VersionedIdentifier,
        localLibraryName: String,
    ): CompiledLibrary {
        val includeDef = resolveIncludeRef(libraryIdentifier, localLibraryName)
        return resolveLibraryFromIncludeDef(includeDef!!)
    }

    fun resolveLibraryFromIncludeDef(includeDef: IncludeDef): CompiledLibrary {
        val targetLibraryIdentifier =
            VersionedIdentifier()
                .withSystem(getUriPart(includeDef.path))
                .withId(getNamePart(includeDef.path))
                .withVersion(includeDef.version)

        return resolveLibrary(targetLibraryIdentifier)
    }

    fun resolveLibrary(libraryIdentifier: VersionedIdentifier): CompiledLibrary {
        // TODO: Need to support loading from ELM so we don't need options.
        val referencedLibrary = libraryManager.resolveLibrary(libraryIdentifier)

        // TODO: Report translation errors here...
        // for (CqlTranslatorException error : errors) {
        //    this.recordParsingException(error);
        // }
        return referencedLibrary
    }

    private companion object {
        // Bound the inlining depth so deeply nested (or pathological) call chains cannot overflow
        // the stack; beyond the cap we fall back to the default handling (a safe superset).
        private const val MAX_INLINE_DEPTH = 32
    }
}
