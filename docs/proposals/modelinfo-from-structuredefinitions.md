# Proposal: ModelInfo from FHIR StructureDefinitions

- Status: Proposed
- Date: 2026-12-06
- Related ADR: [ADR 006](../DECISIONS.md#adr-006-generate-modelinfo-from-fhir-structuredefinitions)
- Issue: [#842](https://github.com/cqframework/clinical_quality_language/issues/842)

The translator should build a CQL ModelInfo directly from an IG's StructureDefinitions. Each IG gets one model, which requires the models of the IGs it depends on. Each model also comes with a generated Common library of fluent functions for the IG's extensions.

For now, the base is the FHIR model from the Using CQL IG. The US Core and US Quality Core models are generated on top of it as Derived ModelInfo. This tooling replaces cqf-tooling's model info generation. In a later phase, that includes the base FHIR model itself.

## Goals and scope

The generator turns a set of StructureDefinitions into an ordinary `ModelInfo`. Nothing downstream of `ModelManager` has to know where a model came from.

- **One model per IG.** Each IG's profiles, extensions and complex types become one model. The model is named and versioned per Using CQL CR 6.1.
- **Derived ModelInfo first.** Profiles derive from the class of their `baseDefinition`, and element types stay FHIR types. FHIRHelpers conversions come from the FHIR model. us-cql-ig adopted this style for `USCore 6.1.0-derived`, and US Quality Core 0.5.0 builds on it.
- **Layered.** A model lists the models of its dependency IGs in `requiredModelInfo`. It refers to their classes by qualified name.
- **Same code at runtime and offline.** The translator can generate a model on `using`. A CLI command writes the same model as XML for an IG to publish.
- **No per-IG code.** Everything an IG needs to say goes in `cqf-modelInfo-*` extensions or a `cql-modelinfosettings` Parameters resource. The Using CQL IG already defines both.
- **Extensions through a Common library.** Each model ships with a generated CQL library of fluent functions, one per extension the IG defines. This makes `Patient.race()` work without extension elements on the class.
- **Replaces cqf-tooling.** The same tooling builds model infos for future versions of base FHIR and of each IG. cqf-tooling's generator and its per-IG code can then be retired.

The first release targets R4 IGs on top of the published FHIR 4.0.1 model. These follow in later phases:

- Profile-informed (flattened) ModelInfo;
- generating the base FHIR model from the core package;
- other FHIR versions.

## At a glance

```mermaid
flowchart LR
  subgraph IGs["IG packages (StructureDefinitions + settings)"]
    CQLIG["Using CQL IG<br/>(HL7/cql-ig)"]
    USCQL["US CQL<br/>(HL7/us-cql-ig)"]
    USQC["US Quality Core<br/>(FHIR/us-quality-core)"]
  end
  B["ModelInfoBuilder<br/>+ CommonLibraryBuilder"]
  subgraph Models["Model chain (requiredModelInfo)"]
    FHIR["FHIR 4.0.1<br/>(published; generated in phase 5)"]
    USCore["USCore + USCoreCommon"]
    USQCM["USQualityCore + USQualityCoreCommon"]
  end
  CQLIG -.-> FHIR
  USCQL --> B
  USQC --> B
  B --> USCore
  B --> USQCM
  USQCM -- requires --> USCore
  USCore -- requires --> FHIR
  USQCM -- requires --> FHIR
```

The builder turns each IG's StructureDefinitions into two things:

- a model that requires the models of the IGs it depends on;
- that model's Common library.

The FHIR model at the bottom is the Using CQL IG's published model until phase 5 generates it too.

## Inputs and model identity

The input is an IG's NPM package plus the packages it depends on. `cqf-fhir-npm` already loads these through HAPI's package cache.

- **Classes.** One class for each StructureDefinition the IG defines with:
  - `derivation = constraint` (profiles and extensions), or
  - `kind = complex-type`.

  A StructureDefinition is skipped when `cqf-modelInfo-isIncluded` is false.
- **Settings.** The builder reads settings from:
  - a `cql-modelinfosettings` Parameters resource in the package, if there is one;
  - otherwise, the `cqf-modelInfoSettings` and `cqf-modelInfo-*` extensions on the ImplementationGuide and StructureDefinitions.

  Settings win over extensions, so an IG can configure profiles it does not own.
- **Model identity** follows CR 6.1:

| ModelInfo attribute | Source | US Quality Core example |
| --- | --- | --- |
| `name` | settings `modelName`, else the IG's `name` | `USQualityCore` |
| `url` | IG `canonicalBase` (`modelUrl` overrides) | `http://fhir.org/guides/onc/us-quality-core` |
| `version` | settings `modelVersion`, else the `cqf-modelInfoSettings` extension, else the package version; used as given, with no suffix added | `0.5.0` |
| `targetUrl`, `targetQualifier` | the FHIR model's url; settings, else lower-cased name | `http://hl7.org/fhir`, `usqualitycore` |
| `patientClassName` | settings, else the included profile of Patient | `Patient` |
| `requiredModelInfo` | one per dependency IG that contributes a base type (see Layering) | `FHIR 4.0.1`, `USCore 6.1.0-derived` |

The version is used as given, so a generated model can have the same name and version as a different model. us-cql-ig's settings give US Core the version `6.1.0`, so the generated model is `USCore 6.1.0`, the same name, url and version as the flattened `uscore-modelinfo-6.1.0.xml` bundled in `quick`. QI-Core 6.0.0 is in the same position. This is a known limitation:

- `ModelManager.resolveModel` checks its global cache, keyed by name and version, before any provider. A process that has already loaded one of the two models, such as a language server or HAPI, keeps serving it, whatever the provider order.
- A library's ELM says `using USCore version '6.1.0'` either way, so it doesn't tell an engine or a reader which model the library was compiled against.
- The published US Quality Core 0.5.0 requires `USCore 6.1.0-derived`. On top of a generated `USCore 6.1.0`, a library would use two versions of US Core, which the translator rejects. A published and a generated model can share a chain only when their versions agree, as the `requiredModelInfo` example above does when the settings say `6.1.0-derived`.

The provider only generates. A prebuilt `Library/<Name>-ModelInfo` in a package is served by `NpmModelInfoProvider`, so an IG that publishes its own model keeps full control, and when both serve a model of the same name and version, the order the providers are registered in decides. A model the provider generates builds on a dependency's model as it will be served at compile time. That model must be Derived: a flattened model, such as the one QI-Core 6.0.0 publishes, has types of its own rather than FHIR's, and building on it is an error.

Settings and prebuilt resources are read only from a package's own `package` folder, never from `example`. The Using CQL IG 2.0.0 ships settings for QI-Core 7.0.0 as an example, which would otherwise rename QI-Core 6.0.0's model.

## Snapshot vs differential

The builder reads snapshots. By default it restates every element of each profile, as the published derived models do. A new `emitChangedOnly` setting (boolean, default false) instead emits only what a profile changes relative to its base class.

- **Why not the differential alone.** The differential is missing three things:
  - constraints inherited from intermediate profiles;
  - the types of slices;
  - choices narrowed in a parent profile.

  SUSHI output without `-s` broke cqf-tooling for exactly this reason.
- **Restated by default.** Some tools read a class's own elements, such as the language server's completion and documentation pages. With restated elements they see every element. The output also matches the published models: `USQualityCore.Patient` has 27 elements, all identical to US Core's.
- **`emitChangedOnly`.** An element of the snapshot is emitted only if:
  - it is new;
  - its CQL type differs from the type of the same element on the base class; or
  - it is prohibited (`max = 0`), so its `prohibited="true"` is kept (see Mapping rules).

  Type here means the element type after cardinality, choice narrowing and `type.profile` are applied. The translator inherits the other elements through `baseType`. The model is smaller and compiles the same. `emitChangedOnly` is a `cql-modelinfosettings` parameter next to `flatten` and `useCqlPrimitives`, to be proposed to the Using CQL IG.
- **Check.** An element that redeclares an inherited one, whether restated or changed, must be a subtype of the inherited type. `ClassType` already enforces this and throws `InvalidRedeclarationException`, so for most elements a bad profile fails at build time, not in an author's library. An element that redeclares a choice-typed one is checked with `isCompatibleWith` rather than subtyping, so a narrowing that isn't valid can get through there.
- **Differential-only packages.** The JVM provider fills in a missing snapshot with HAPI's `ProfileUtilities.generateSnapshot`, using the dependency packages it has already loaded. The core builder never sees a differential.
- **Runtime dependencies.** Snapshot generation needs `commons-collections4` at runtime. HAPI's package cache needs `jackson-databind` whenever `~/.fhir/fhir-settings.json` exists, as it does for IG Publisher users. Both are now declared; before, the existing `NpmPackageManagerTests` failed on any machine with that settings file.

## Mapping rules

The rules are the Using CQL IG's Derived ModelInfo rules. The cqf-tooling special cases are replaced by settings or general rules.

| ModelInfo | From | Change from cqf-tooling |
| --- | --- | --- |
| Class `name` | `sd.name` as an identifier, model-name prefix stripped (see [Type definitions](#type-definitions) → Names) | none |
| `identifier` | `sd.url` | none |
| `label` | `cqf-modelInfo-label`, else `sd.title` | none |
| `retrievable` | `kind = resource` and not abstract, unless `cqf-modelInfo-isRetrievable` says otherwise | none |
| Class `target` | `sd.type`, always emitted | USQualityCore omits it when the name equals the type |
| `baseType` | the class built for `sd.baseDefinition`, in whichever model owns it | resolved by canonical, not a hard-coded URL-to-model map |
| `primaryCodePath` | the settings, then `cqf-modelInfo-primaryCodePath`, else the base class's; a path whose first step names no element of the class is ignored, with a warning; a retrievable profile left with none is reported in the warnings if it has a `code`, `type` or `category` element, unless its configured path was already ignored with a warning | the ~100-entry per-IG maps go away; a profile no longer ends up with none, which the translator doesn't inherit, so it couldn't be retrieved by code |
| Element `name` | last path segment, `[x]` removed | none |
| Element type | `type.code`, or the class of `type.profile`; several types, or several profiles of one type, give a `ChoiceTypeSpecifier` when the inherited element is a choice or there is none, so an expression can reach each of them; otherwise the element keeps its inherited type, with a warning, because a choice can't redeclare a single type; the element it profiles decides list-ness, so `base.max` > 1 gives a `ListTypeSpecifier` even when the profile caps it at 1, unless the inherited class already declares it singular (see below) | uses the profile's `max`, so published models declare some list elements singular, e.g. US Core's `Coverage.payor` |
| BackboneElement classes | named `<Class>.<Path>`, e.g. `USCore.BloodPressureProfile.Component` | named by resource path, so two profiles of one resource clash; per-profile names are required |
| Required `code` bindings | the FHIR model's existing enum class, e.g. `FHIR.AdministrativeGender` | new classes written into the FHIR namespace |
| `contentReference` | the class of the referenced path in the same profile, at any depth | only one level deep |
| Extension definitions | none in Derived mode, since no element is typed by one; Profile-informed mode emits one class per extension and uses it as the element's type | the published US Core derived model has 6 extension classes that nothing references; `USCore.RaceExtension` has only `url` |
| Slices and extension elements | not emitted in Derived mode; extensions are reached through the Common library, and Profile-informed mode adds slices later | none |

A class cannot drop an inherited element, so an element with `max = 0` is not removed. It is recorded with `prohibited="true"`, which the translator already reads.

A profile that caps a list-valued element at 1 still gets a list. The translator would accept a singular element there, since a redeclared `List<T>` may narrow to `T`. But a profile constrains a resource without changing its structure: a retrieve still returns the base resource, whose property is a list. The data access layer can't yet unwrap a list capped at 1, so an expression typed against a singular element would fail at run time. Once it can, the element can be singular.

The exception is an element the inherited class already declares singular, as the published USCore 6.1.0-derived does for `CareTeam.participant.role` and `Coverage.payor`. A redeclaration can't widen `T` to `List<T>`, so the element stays singular, with a warning. The model then loads in a chain with the published one, though the element fails at run time if it is reached.

## Type definitions

There is no separate mode for the base FHIR model. Each StructureDefinition is either a type definition (a specialization: a resource, data type or primitive) or a profile (a constraint), and the rules follow from which it is. FHIR core is a package of type definitions and profiles. An IG that defines resources of its own gets classes for them alongside its profiles.

- **Classes.** Every type definition and profile gets a class, FHIR's own profiles (`vitalsigns`, `bp`, `ShareableLibrary`) included. Extensions and logical models get none. A class with no `baseDefinition` (`Element`, `Resource`) derives from `System.Any`.
- **Names.** A class is named for its StructureDefinition's name if that is an identifier (`string`). Otherwise the name's words are joined in upper camel case (`observation-bp` gives `ObservationBp`). A model-name prefix is then removed, if what remains starts with a letter: `USCorePatientProfile` gives `USCore.PatientProfile`, and QI-Core's `QICorePatient` gives `QICore.Patient`. Where two StructureDefinitions give the same class name, as R4's five profiles called "Example Lipid Profile" do, each takes its id instead, and an id that gives a name already taken has a number added, with a warning. A class can share its unqualified name with a class of another model; type names resolve only in models a library uses (see [Translator changes](#translator-changes)).
- **Labels by default.** Without a configured label, a profile of a type another model defines is labelled with its title, as published IG models are. A class in the model that defines its type is labelled with its name, as the published FHIR models are. The translator resolves labels across every model a library uses, and FHIR's vitalsigns profile has the title "Vital Signs Profile", which US Core's settings give its own vital signs profile.
- **Elements.** A type definition has the elements it defines (`base.path` is its own path), not those it inherits. A profile restates the elements of the type it constrains, as before.
- **Primitives.** A primitive's `value` has the CQL type of the primitive it specializes, so `positiveInt.value` is a `System.Integer`, though R4's snapshot types it as a string. An element of a type definition with a FHIRPath type has the FHIR type it has in instances (`Extension.url` is a `uri`), except an element's own id. `Resource.id` is an `id`, which R4's snapshot gets wrong. R5's `integer64.value` is a `System.Long`: its snapshot says `System.Integer`, but FHIRPath and CQL both have `Long` for a 64-bit integer.
- **Enums.** A `code` element of a type definition with a required binding gets an enum class named for the binding (`AdministrativeGender`, `Messageheader_Response_Request`). It derives from `Element` and has a `value` string. A binding named like a class takes the suffix `Code`: R5's `SubscriptionStatus` is both a resource and a binding, so its enum is `SubscriptionStatusCode`. A binding name with no letters or digits (R5 has some called `??`) gives none.
- **Retrievable.** A resource is retrievable unless it is abstract. `Resource` itself, the root of the resources, is the exception, since `[Resource]` retrieves every resource. It has no base in R4, and the abstract `Base` in R5. Settings override.
- **Conversions.** The model declares the FHIRHelpers conversions the published FHIR models declare, a fixed table, for the types it defines, then `ToString` for each enum class. A model that defines none of those types, such as an IG with resources of its own, declares no conversions, and its enums are read through `value`.
- **Contexts.** A package that defines resources takes a context from each CompartmentDefinition whose resource it defines. There is one per code: R4 also ships an example Device compartment. Each resource gets its relationships to those contexts. A relationship's key is the element the compartment's search parameter searches (`subject`, `agent.who`). The patient class and birth date come from the settings, else from the Patient context, with `.value` when the birth date is one of the model's own primitives.
- **Target.** A profile's class has the type it constrains as its target, so a retrieve of `ObservationBp` asks for an Observation. This includes SimpleQuantity, so `FHIR.SimpleQuantity { ... }` is written as a Quantity in ELM. That is the one ELM difference from the published model across the libraries tested.
- **Metadata.** With `includeMetadata`, elements carry their short description, definition, comment and binding, and the invariants their definition declares. Resources carry a search for each SearchParameter, with its path for the resource, typed by the parameter's type or targets. Experimental and composite parameters, and those whose expression does not start from the resource, give none.
- **Labels.** The translator resolves type names through labels, so a configured label that names another class, or that another class has, is ignored with a warning. The Using CQL IG 2.0.0 settings for FHIR label CommunicationRequest `AllergyIntolerance`, which sent `[AllergyIntolerance]` to the wrong class. The 3.0.0 settings fix this and the primary code paths.
- **Target URL.** A `targetUrl` equal to the model's own url is dropped. Otherwise the translator would rewrite each `using` of the model to it, without a version.
- **Primary code path.** It comes from the settings or the extension, else the base class's. Failing both, a retrievable resource takes the first of `code`, `type` and `category` that is a CodeableConcept, Coding or code. A configured one-step path to a CodeableReference reads through its `concept`: R4's `MedicationRequest.medication` is `medication.concept` in R5.
- **Settings for later versions.** A FHIR core package with no settings for its version takes the latest settings for another version of FHIR, without their version, with a warning. The Using CQL IG publishes settings for 4.0.1 only, and most of what they configure holds in R5.
- **FHIRHelpers.** It is generated for each generated FHIR model. The parts that are the same for every version are written as the Using CQL IG publishes them (FHIRHelpers 4.0.2, with the precision-aware `ToDateTime`, `ToDecimal` and `ToTime`). The rest follows from the model: `ToValue` (from `Extension.value[x]`), `ToString` for each enum, and the primitive conversions and `getValue` functions. For 4.0.1 it matches the published library line for line, but for its version, which is the model's.
- **Core packages in the provider and CLI.** Given a FHIR core package, the provider generates the FHIR model, and serves FHIRHelpers for it, when no published model exists for that version (R5) or `generateFhirModel` is on, as the CLI sets it when `--ig` names a core package. IG models then build on it. `cql-to-elm-cli modelinfo --ig hl7.fhir.r5.core#5.0.0` writes `FHIR-ModelInfo.xml` and `FHIRHelpers.cql`.

## Common library

Every generated model comes with a generated CQL library of fluent functions, one per extension the IG defines. Derived classes carry no extension elements, so these functions are how an author reaches race, ethnicity or birth sex: `Patient.race()`.

| Part | Rule | US Core example |
| --- | --- | --- |
| Library identity | `<modelName>Common`, same version as the model; `using FHIR` only, and no `include`: it compares `url.value`, so it needs no `FHIRHelpers` | `USCoreCommon` 6.1.0 |
| One function per | extension × each `element` context it declares, with the context's FHIR type as the argument, so every profile of that type can call it; a `Resource` context means `FHIR.DomainResource`, and a path such as `Encounter.diagnosis` means its type | `race(patient FHIR.Patient)` |
| Function name | extension `name`, model prefix and `Extension` suffix removed, lower camel case; settings `label` overrides | `USCoreRaceExtension` → `race` |
| Simple extension | returns its `value[x]`, cast to the extension's value type, or a `Choice` if several | `birthSex()` returns `FHIR.code` |
| Complex extension | returns a tuple with an element per sub-extension, each typed like a simple extension's value; no extension class or cast is needed | `race().ombCategory` |
| Cardinality | a single value when the IG's profiles slice the extension on the function's context type and every such slice caps it at 1, a list otherwise; a type the profiles cap it on that derives from a context type, such as ServiceRequest under a `Resource` context, gets its own single-valued function; a sub-extension is single when the extension caps it at 1 | `race()` is single; `race().ombCategory` is a list (max 5) |
| Body | `singleton from (X.extension E where E.url.value = '<canonical>')`, then `.value as T` or the tuple; `modifierExtension` for a modifier extension | |

Edge cases:

- **Single values on a base type.** A single-valued function takes the base FHIR type, as `race(patient FHIR.Patient)` does, so it can be called on any instance of that type. Data with more than one such extension, valid under another IG or not conformant, makes `singleton from` raise a run-time error. The published `USCoreCommon`, and FHIRCommon's `ext()`, behave the same way.
- **Name collisions in one library.** When two extensions give the same function name and context type, the first in the package's order is kept, and the other is skipped with a warning, so it has no function. Functions with the same name on related types, where one's context type derives from the other's, are kept, with a warning that which extension a call reads depends on its argument's static type.
- **Several Common libraries.** Each Common library has functions only for its own IG's extensions, so a QI-Core author includes `USCoreCommon` as well as `QICoreCommon`. If two Common libraries in a chain define a function with the same name on the same FHIR type, a fluent call to it is ambiguous. Today the translator reports nothing and calls the function in whichever library was included first, and an author can't choose the other: a fluent call can't name a library, and a fluent function can't be called without fluent syntax. How such a call should resolve is a translator question that needs a clarification in the CQL specification ([#2025](https://github.com/cqframework/clinical_quality_language/issues/2025)), and it is out of scope here. Until then, the builder warns when a function it generates has the same name and context type as one in a required model's Common library.

The library is delivered three ways:

- The provider serves it to the translator through a `LibrarySourceProvider`.
- The CLI writes it as `.cql` next to the model XML.
- An IG can publish it as `Library/<modelName>Common`.

As with the model, a Common library published in the package is used instead of generating one. The generator must still be able to produce a Common library for every model, even though it won't always be used. During initial development, generated libraries are compared with the published ones, such as us-cql-ig's `USCoreCommon` and `QICoreCommon`. The comparison shows gaps in the generator and what else could be automated.

Libraries that include a Common library without a version must be compiled in their own namespace. us-cql-ig's `QICoreCommonTests` says `include QICoreCommon`. Compiled in `hl7.fhir.us.cql`, it gets us-cql-ig's library; compiled outside any namespace, it gets the generated QI-Core Common library. The provider registers each IG's package id and canonical as a namespace, unless one is already registered.

## Layering

A model requires exactly the models that own its base types, found by canonical URL. US Quality Core's profiles derive from US Core's and FHIR's, so it requires both.

1. Index every StructureDefinition in the IG and its dependency packages by canonical URL, keeping the package each came from. This replaces cqf-tooling's index by URL tail, which breaks when two IGs reuse an id.
2. For each included class, resolve `baseDefinition` and each `type.profile` to a canonical.
   - If the canonical belongs to this IG, use the class being built.
   - If it belongs to a dependency package, ask `ModelManager` for that package's model.
3. The dependency's model comes from the normal provider chain. That is the package's published `Library/<Name>-ModelInfo` if it has one; otherwise the model is generated the same way. A hand-built model and a generated one can sit in the same chain.
4. Core FHIR canonicals (`http://hl7.org/fhir/StructureDefinition/*`) map to the FHIR model.
   - Until phase 5, that is the Using CQL IG's published `FHIR 4.0.1` model info.
   - After phase 5, it is a model generated from the core package by the same builder.
5. Each model that supplied a type becomes a `requiredModelInfo` entry with name, url and version, listed after the models it requires and otherwise by name, so the output doesn't depend on the order the StructureDefinitions are read in. Types are written qualified, e.g. `baseType="USCore.PatientProfile"`.

The translator allows one version of a model per library. Suppose two dependencies require different versions of US Core. The builder fails and names both paths, instead of the late conflict the language server logs today.

Layering follows the packages that are loaded. US Core 6.1.0's QuestionnaireResponse profile is based on SDC's, so the generated US Core requires `StructuredDataCapture 3.0.0`. SDC's package must then be available wherever a library using US Core is compiled.

- **Missing packages.** If no loaded package has the canonical of a base type or a `type.profile`, the builder fails and names the canonical and the package that should supply it. It doesn't fall back to another base, so the same model is never built differently on two machines.
- **Versioned canonicals.** A canonical with a version (`baseDefinition|x`) resolves only to that version of its package.
- **Two versions of a canonical.** If the dependency packages hold the same canonical in two versions and an unversioned reference could mean either, the builder fails and names both, as it does for two versions of a model.

## Translator changes

Today, a library that says only `using USQualityCore` cannot compare a FHIR-typed element. Layered models need the translator to load conversions from required models.

These results were compiled against the published US Quality Core 0.5.0 and USCore 6.1.0-derived model infos:

| CQL | Result |
| --- | --- |
| `using USQualityCore` then `Patient.active = true` | error: Could not resolve call to operator Equal with signature (FHIR.boolean, System.Boolean) |
| the same with `using FHIR version '4.0.1'` added | compiles, with `FHIRHelpers.ToBoolean` applied |
| `["US Quality Core Patient"]` | compiles: `dataType` `{http://hl7.org/fhir}Patient`, `templateId` the profile URL |

Changes, all in `cql-to-elm`:

- **Conversions.** `LibraryBuilder.loadModel` adds a model's `conversionInfo` to the conversion map, but only for models named in a `using`. It should also add, transitively, the conversions of every model in `requiredModelInfo`.
- **Labels and names.** Type names and labels resolve only in models a library names in a `using`, as today. They don't resolve from required models, though conversions do. FHIR's classes have labels equal to their names (`label="Patient"`), so with only `using USQualityCore`, a label from FHIR would make `[Patient]` retrieve the base resource instead of `USQualityCore.Patient`, silently.
- **Well-known names.** `ModelManager` lets FHIR, USCore and QICore resolve without a namespace. A generated model is resolved by namespace (`IG.packageId`). This works today but needs a test.
- **Provider order.** The generating provider must be registered ahead of the bundled `quick` providers, as the CLI already does for `NpmModelInfoProvider`. Otherwise `using USCore version '6.1.0'` gets the bundled flattened model, not the IG's.

## Code layout

The builder is a pure multiplatform module with no HAPI dependency, so the JS and Wasm translator can use it too. Only package loading and snapshot generation are JVM-only.

| Piece | Module | Depends on |
| --- | --- | --- |
| StructureDefinition and ElementDefinition views: the fields the rules read, parsed from FHIR JSON with kotlinx.serialization | new `modelinfo-fhir`, `commonMain` | `:cql` |
| `ModelInfoBuilder`: SDs + settings + a resolver for other models' classes in, `org.hl7.elm_modelinfo.r1.ModelInfo` out | `modelinfo-fhir`, `commonMain` | `:cql` |
| `CommonLibraryBuilder`: extension SDs + the built model in, Common library CQL source out | `modelinfo-fhir`, `commonMain` | `:cql` |
| `StructureDefinitionModelInfoProvider`: a `ModelInfoProvider` and `NamespaceAware`; maps a model identifier to a package, prefers a published model, else generates; fills missing snapshots; caches per package version; also a `LibrarySourceProvider` for the Common library | `cqf-fhir-npm` | `modelinfo-fhir`, HAPI |
| CLI command that writes a package's model as XML and its Common library as CQL | `cql-to-elm-cli` | `cqf-fhir-npm` |

The builder resolves classes from other models through a small resolver interface. The provider backs that interface with `ModelManager`, so the builder never parses another model's XML. The generated Kotlin `ModelInfo` classes already serialize to XML and JSON, so the CLI needs no new writer.

The CLI writes a model and its Common library from an IG's package:

```
cql-to-elm-cli modelinfo --ig hl7.fhir.us.core#6.1.0 --package hl7.fhir.us.cql#2.0.0 --output out
```

`--ig` and `--package` take `id#version` from the package cache, or a package folder. `--settings` takes a `cql-modelinfosettings` Parameters file. The IG's dependencies come from the cache. The CLI writes indented `<Model>-ModelInfo.xml` and `<Model>Common.cql`, and prints warnings to stderr.

The new module replaces cqf-tooling's generator for every model, including base FHIR once phase 5 lands. In the meantime, cqf-tooling can call the CLI or depend on the module.

## Phases

Each phase lands as its own PR. The first one is checked against the model infos the IGs already publish.

1. **Translator support for layered models.** Load conversions transitively from required models. Type names and labels still resolve only in used models.
   - Test: with only `using USQualityCore`, `Patient.active = true` compiles against the published 0.5.0 and 6.1.0-derived files.
2. **Builder core.** The SD views and the Derived rules in `modelinfo-fhir`, including `emitChangedOnly`.
   - Test: build US Core 6.1.0 and US Quality Core 0.5.0 from their packages and compare them with the published files, class by class.
   - Every difference is listed with its reason in an expected-differences file: per-profile backbone names, a class `target` that is always present, no extension or slice classes, `primaryCodePath` from the settings or the base class, list elements kept as lists where a profile caps them at 1, and elements the published models are missing.
   - With `emitChangedOnly`, every class must resolve through `ModelManager` to the same elements, inherited ones included.
3. **Common library, then provider and CLI**, in two PRs.
   - First, `CommonLibraryBuilder` in `modelinfo-fhir`. Test: build the US Core and QI-Core Common libraries, compile them, and compile `Patient.race().ombCategory` against the generated US Core. Compare them with us-cql-ig's `USCoreCommon` and `QICoreCommon`, listing every difference with its reason.
   - Then `StructureDefinitionModelInfoProvider` with snapshot filling, its library source provider, and the CLI command. Test: compile us-cql-ig's `USCoreCommon`, `USCoreElements`, `USCoreTests`, `QICoreCommon` and `QICoreCommonTests` against generated US Core 6.1.0 and QI-Core 6.0.0.
4. **Profile-informed mode (on hold).** Profile-informed authoring flattens the hierarchy, which prevents reuse, and it makes difficulties for the translator. CQL 2.0 offers better ways to get the same result, so this phase is deferred and phase 5 comes next.
   - The planned scope was extension classes, slice and extension elements with `target` maps, CQL primitives, and the `cqf-notDoneValueSet` choice.
5. **Base FHIR model and other versions**, in two PRs.
   - First, the type definition rules (see [Type definitions](#type-definitions)), so the builder builds the FHIR model from the core package, with metadata when asked. Test: compare FHIR 4.0.1 built from `hl7.fhir.r4.core` with the Using CQL IG 3.0.0 CI build's model, and with metadata against the translator's bundled model, listing every difference with its reason. Then translate FHIRHelpers, FHIRCommon, their tests and CumulativeMedicationDuration against both models, and require the same ELM.
   - Then provider and CLI support for core packages, R5 and later, and a generated FHIRHelpers for each version, checked against the published FHIRHelpers 4.0.1.
   - After this phase, cqf-tooling's generator can be retired.

## Decisions

- **Elements.** By default, profiles restate every element. With the `emitChangedOnly` setting (default false), only changed elements are emitted.
- **Backbone class names.** Backbone classes are named per profile (`USCore.BloodPressureProfile.Component`). Otherwise two profiles of the same resource would produce clashing classes. Libraries that name `USCore.Observation.Component` must change.
- **Version.** The model's version is taken as given from the settings. If the settings don't give one, it comes from the configuration extensions, and failing that from the package version. No `-derived` suffix is added.
- **Extensions in Derived mode.** Classes have no extension elements. Each model carries a generated Common library whose fluent functions reach extensions.
- **Common library.** The generator always produces a `<modelName>Common` library. As with the model, a Common library published in the package is served by `NpmLibrarySourceProvider`, ahead of the generated one when it is registered first. At first, generated libraries are compared with the published `USCoreCommon` and `QICoreCommon` to find gaps and further automation.
- **Published models.** The provider only generates. A model or Common library a package publishes is served by `NpmModelInfoProvider` and `NpmLibrarySourceProvider`, and the order the providers are registered in decides between a published and a generated one. The CLI registers the published ones first. A published flattened model cannot stand in for a derived one: building a Derived model on one is an error.
- **Extension classes.** Derived models emit no classes for extension definitions. Nothing in a Derived model is typed by one, and the Common library works on `FHIR.Extension`. A complex extension's function returns a tuple with an element per sub-extension, as the published `USCoreCommon` does, e.g. `Patient.race().ombCategory`. Profile-informed models emit extension classes and use them as element types.
- **FHIR base model.** This tooling generates the base FHIR model in phase 5, by the same rules as any package. There is no separate mode: type definitions and profiles alike, and FHIR's own profiles get classes. It replaces cqf-tooling's model info generation entirely, and builds model infos for future versions of base FHIR and of the IGs.
- **Profile-informed mode.** On hold. It flattens the hierarchy, which prevents reuse, and complicates the translator. CQL 2.0 offers better ways to the same result.
- **Reference FHIR model.** Generated FHIR models are compared with the Using CQL IG 3.0.0 CI build's model and settings, which correct 2.0.0's labels and primary code paths, until 3.0.0 is published.

## Sources

- [Issue #842: Add dynamic modelinfo provider](https://github.com/cqframework/clinical_quality_language/issues/842)
- [Using CQL with FHIR: Using ModelInfo](https://build.fhir.org/ig/HL7/cql-ig/en/using-modelinfo.html) (Derived and Profile-informed rules, CR 6.1, settings)
- [HL7/cql-ig](https://github.com/HL7/cql-ig): `input/cql/fhir-modelinfo-4.0.1.xml`
- [HL7/us-cql-ig](https://github.com/HL7/us-cql-ig): `input/cql/uscore-modelinfo-6.1.0-derived.xml`, `input/resources/parameters/Parameters-uscore-6-1-0-modelinfo-settings.json`
- [FHIR/us-quality-core](https://github.com/FHIR/us-quality-core): `input/cql/usqualitycore-modelinfo-0.5.0.xml`
- [cqframework/cqf-tooling](https://github.com/cqframework/cqf-tooling): `org.opencds.cqf.tooling.modelinfo`, and [PR #551](https://github.com/cqframework/cqf-tooling/pull/551) (flatten option)
- In this repo: `ModelImporter.kt`, `LibraryBuilder.kt` (`loadModel`, `resolveLabel`), `ClassType.kt` (element redeclaration check), `cqf-fhir-npm/.../NpmModelInfoProvider.kt`, `schemas/model/modelinfo.xsd`
