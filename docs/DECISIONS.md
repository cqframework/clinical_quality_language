<!--
This file is an append-only log of important (i.e. "irreversible") decisions.
Add new decisions to the top, just after this header.

"Irreversible" decisions are those whose reversal would be expensive due to cross-cutting impact
(e.g., architectural structure, data ownership, platform commitments, or cross-team operating models).
If changing the decision later would require coordinated work across teams, data migration, customer-facing changes, or executive alignment, it belongs in an ADR.

Template:
## ADR NNN: Short Title
- Status: Proposed | Accepted | Superseded | Reversed
- Date: YYYY-MM-DD
- Context: 2–4 sentences on the problem/constraints.
- Decision: The choice and scope; include any key parameters or versions.
- Consequences: What gets easier/harder; risks; follow-ups.
- Alternatives: Top 1–2 rejected options with a one-liner why not.
- References: Links to PRs/discussions/issues/specs; related ADRs. (optional)

-->

# Architecture Decision Record

## ADR 006: Generate ModelInfo from FHIR StructureDefinitions
- Status: Proposed
- Date: 2026-12-06
- Context: FHIR model infos for CQL (FHIR, US Core, QI-Core, US Quality Core) are generated offline by cqf-tooling. That tool has hard-coded per-IG maps, needs snapshots, and produces flattened models that each require only `System`. Newer IGs publish Derived model infos that layer on one another through `requiredModelInfo`: US Quality Core requires US Core, which requires FHIR. The translator does not fully support these layered models yet: with only `using USQualityCore`, `Patient.active = true` fails because conversions are only loaded for models named in a `using`. Issue #842 asks for model infos to be built dynamically from an IG's StructureDefinitions.
- Decision: Build ModelInfo directly from an IG's StructureDefinitions in this repository, one model per IG, layered through `requiredModelInfo`. The Using CQL IG's Derived ModelInfo rules apply, and the model identity follows CR 6.1.
  - Configuration comes only from the `cql-modelinfosettings` Parameters resource or the `cqf-modelInfo-*` extensions. There is no per-IG code.
  - Snapshots are read. By default every element is restated; a new `emitChangedOnly` setting (default false) emits only the elements a profile changes.
  - BackboneElement classes are named per profile.
  - The version is used as given by the settings, the extensions, or the package version. A generated model can then have the same name and version as a flattened one, such as `USCore 6.1.0`; the proposal records this as a known limitation.
  - Extensions are not class elements. Each model ships with a generated Common library of fluent functions, one per extension. A published Common library in the package is used instead, as with the model. Generated libraries are first compared with the published `USCoreCommon` and `QICoreCommon` to find gaps.
  - Derived models emit no classes for extension definitions, because nothing in them is typed by one. A complex extension's function returns a tuple with an element per sub-extension, as the published `USCoreCommon` does, e.g. `Patient.race().ombCategory`. Extension classes are emitted only in Profile-informed mode.
  - The translator loads conversions transitively from required models. Type names and labels resolve only in models a library names in a `using`, so a label from FHIR can't shadow a profile's class.
  - The builder is a new KMP module, `modelinfo-fhir`. The JVM provider in `cqf-fhir-npm` loads packages and fills in missing snapshots. A CLI command writes the model as XML and its Common library as CQL.
  - The tooling replaces cqf-tooling's model info generation entirely. A later phase generates the base FHIR model and future FHIR versions.
- Consequences: Model infos are built from published packages, so new IG versions need no tooling changes. Models are layered rather than flattened, which avoids duplicating the classes of each dependency. JS and Wasm consumers can generate models too. Two changes may break existing libraries: per-profile backbone names break libraries that name `USCore.Observation.Component`, and Derived models move extension access from elements to fluent functions.
- Alternatives:
  - Keep generating with cqf-tooling: Rejected because of its per-IG code, because it can't run in the translator at `using` time, and because it can't target JS.
  - Read the differential only: Rejected because it omits inherited constraints, slice types and narrowed choices.
- References: [ModelInfo from StructureDefinitions proposal](proposals/modelinfo-from-structuredefinitions.md); [#842](https://github.com/cqframework/clinical_quality_language/issues/842); [Using CQL with FHIR: Using ModelInfo](https://build.fhir.org/ig/HL7/cql-ig/en/using-modelinfo.html)

## ADR 005: CQL value representation in the KMP engine
- Status: Proposed
- Date: 2026-06-09
- Context: Currently, CQL values are represented in the engine as a mix of Kotlin primitives and interfaces (`kotlin.Boolean`, `kotlin.Int`, `kotlin.collections.Iterable<Any?>`), CQL value classes (`org.opencds.cqf.cql.engine.runtime.Date`, `org.opencds.cqf.cql.engine.runtime.Quantity`), and external classes (HAPI FHIR classes, etc.). The common supertype for engine inputs and outputs is `kotlin.Any?` which affects the engine core and its API.
- Decision: Create a common supertype (`org.opencds.cqf.cql.engine.runtime.Value`) and a sealed hierarchy of classes representing CQL values permitted in the engine. Within the sealed hierarchy, a new class (`org.opencds.cqf.cql.engine.runtime.ClassInstance`) should be used for CQL class instances (non-system structured types), instead of HAPI FHIR classes and other external classes.
- Consequences: Users have a unified representation of CQL values as engine inputs and outputs, with better type safety and maintainability. The core of the engine is decoupled from external libraries which makes it easier to support multiple platforms and reduces the risk of compatibility issues.
- Alternatives:
  - Continue using the current mixed representation: Rejected due to the lack of consistency and type safety.
- References: [CQL Value Types](../engine/cql-value-types.md) - lists all CQL types and their corresponding classes in the engine.

## ADR 004: Flatten repository structure around Kotlin Multiplatform
- Status: Proposed
- Date: 2026-04-22
- Context: The repository layout dates from ~2014 when this directory served as a multi-language clearing house for CQL tooling. Since then `cql-execution` (CoffeeScript) and the C# implementation moved to their own repos, the SQL and BBEdit contributions were abandoned, and `Src/java/` quietly became the actual project — despite being a Kotlin Multiplatform build that targets JVM, JS, and WASM. Contributors cd into `Src/java/` for every command, and the Next.js playground consumes Kotlin/JS outputs through a fragile `file:../../java/build/...` npm dependency that sits outside the Gradle graph.
- Decision: Promote `Src/java/` to the repository root. Move build inputs (`Src/grammar/` → `grammar/`, `Src/cql-lm/schema/` → `schemas/`) alongside. Fold the JS playground and example apps into the Gradle build as modules (`:js:playground`, `:js:npm-cql`, `:examples:js:*`) that consume Kotlin/JS outputs via project dependencies. Move dormant language implementations and 2014-era documents into `archive/`. Delete `Src/java-quickstart/` (12-file pedagogical project with no dependents and stale ANTLR 4.3 references). Compile every sample in `examples/cql/` as part of the build so grammar or type-system changes can't silently rot the sample set.
- Consequences: Contributors no longer need `cd Src/java` for Gradle commands. The JS playground gains correct dependency wiring and is built by `./gradlew build`. Sample CQL cannot rot unnoticed. External links into `raw.githubusercontent.com/.../main/Src/java/...` (modelinfo, FHIRHelpers) break and require a one-time FYI to downstream repos. Rollout is a large diff even with git rename detection; planned as three PRs (archive/delete moves, root promotion + path fixes, JS Gradle modules) so the load-bearing change can land fast while Gradle-ification of the JS surface iterates.
- Alternatives:
  - Leave the structure as-is: Rejected because `Src/java/` actively misleads new contributors (the module set is not Java-only) and the `file:` npm deps remain an ongoing source of friction.
  - Rename `Src/java/` to `Src/kmp/` without flattening: Rejected because it preserves an unnecessary `Src/` level and does not address the JS-outside-Gradle problem.
  - Split into multiple repositories (engine, translator, playground): Rejected as overkill; modules are tightly coupled through the Kotlin/JS artifact outputs and share a release cycle.
- References: [Repo Restructure Proposal](proposals/repo-restructure.md) — full before/after maps, tactical edits, and rollout plan.

## ADR 003: CQL AST Representation
- Status: Proposed
- Date: 2025-01-21
- Context: The existing CQL-to-ELM compiler coverts CQL to ELM directly from the parse tree in a single pass without an intermediate AST. This intermingles parsing concerns with semantic processing (such as type inference, duplicate detection, etc.). The makes maintenance and extension more difficult, as changes to parsing logic can have unintended side effects on semantic processing and ELM generation. An explicit AST would separate these concerns, allowing for clearer, more modular code.
- Decision: Create an explicit AST representation of CQL. The AST will be constructed from the parse tree in a dedicated parsing phase, isolating syntactic concerns. Subsequent semantic analysis and ELM generation phases will operate on the AST, allowing for cleaner separation of responsibilities. The AST will be designed to capture all necessary syntactic and semantic information required for accurate ELM generation.
- Consequences: Editor tooling and analysis features can leverage the AST for more accurate diagnostics and refactorings. Future extensions to CQL (e.g. CQL 2.0) can be accommodated by modifying the AST structure without impacting parsing or ELM generation logic. Replacing ANTLR as the parser becomes possible. Initial development effort is required to design and implement the AST and refactor existing code to use it. Potential performance impact due to additional processing step, though this is mitigated by improved maintainability and extensibility.
- Alternatives: 
   - Continue using parse tree directly: Rejected due to maintenance challenges and difficulty in building editor tooling due to the lossy nature of ELM
   - Maintain multiple branches of the compiler for different versions of CQL: Rejected due to increased complexity and maintenance burden.
   - Use an existing intermediate representation (IR) framework (e.g. Apache Calcite): Rejected because existing IRs did not align well with CQL semantics and would require significant adaptation; loss of KMP compatibility.
- References: See the [AST](../cql/AST.md) design docs for more details. 

## ADR 002: Developer Documentation
- Status: Proposed
- Date: 2025-01-14
- Context: The project reached a complexity threshold where informal documentation was no longer sufficient. Decisions were being revisited repeatedly without a record of prior reasoning. A PR review requested design documentation, but there was no conventional place for it. We needed lightweight structure to communicate expectations without adding tooling overhead.
- Decision: Adopt a minimal docs-as-code approach: a `docs/` folder in the repository with an append-only ADR log and Gradle-based snippet extraction to keep code examples compiling. Module-specific docs remain in their respective directories. A Gradle `buildDocs` task assembles the site (copying module docs, injecting snippets, generating index) into `build/site/`, which GitHub Actions deploys to a `gh-pages` branch for GitHub Pages serving.
- Consequences: Documentation lives close to code and is more likely to stay current. Code snippets are compiled as part of the build, ensuring examples don't rot. No new tools to learn beyond Markdown and Gradle. Requires discipline to update docs alongside code changes. Markdown + Snippets approach is compatible with full static site generators if needs evolve.
- Alternatives:
  - Full documentation framework (e.g., MkDocs, Docusaurus): Rejected due to learning curve and additional build tooling that felt heavyweight for current needs.
  - Ad hoc documentation: Rejected because lack of structure made it unclear where docs should live and what was expected.
  - GitHub Wiki: Rejected because it lives separately from the codebase and historically drifts out of sync with the code.
  - GitHub Pages serving docs/ directly: Rejected because relative links to module docs outside docs/ would 404; assembly step needed.

## ADR 001: Kotlin Multiplatform
- Status: Accepted
- Date: 2024-06-01
- Context: The CQL tooling was originally implemented in Java, targeting only the JVM. There was growing demand to support additional platforms, particularly JavaScript for browser-based and Node.js environments. Maintaining a single codebase that could target multiple platforms was essential to avoid duplicating core logic.
- Decision: Adopt Kotlin Multiplatform (KMP) as the cross-platform strategy. Migrate core modules from Java to Kotlin, enabling compilation to JVM, JS, and potentially other targets from a shared codebase.
- Consequences: Enables JS and other platform targets without maintaining separate implementations. Requires learning Kotlin and KMP-specific patterns. Platform-specific code must be isolated using expect/actual declarations. Build complexity increases with multi-target configuration.
- Alternatives:
  - Maintain a separate JS implementation: Rejected due to significant code duplication and ongoing maintenance burden of keeping two implementations in sync.
  - Use a Java-to-JS transpiler (e.g., TeaVM): Rejected due to limited ecosystem support, potential runtime compatibility issues, and less active community compared to Kotlin Multiplatform.