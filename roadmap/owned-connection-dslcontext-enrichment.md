---
id: R1250
title: "On owned connections Graphitron's DSLContexts carry the consumer's jOOQ configuration and expose the session handle"
status: In Review
bucket: feature
priority: 3
theme: runtime-connection
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# On owned connections Graphitron's DSLContexts carry the consumer's jOOQ configuration and expose the session handle

## Goal

On owned connections a consumer hands the runtime its own jOOQ `Configuration` once, at wiring, and every `DSLContext` Graphitron creates over a leased connection is derived from it, so the listeners, converters, mapper providers and application data the consumer used to put on its own configuration keep working when it moves off the escape hatch. Code that holds only a `DSLContext` and needs the request's signed-in identity reads it through a public, typed `Graphitron.sessionHandle(ctx)`, the same handle `$session` bindings receive, instead of an untyped `ctx.data(...)` value. Running code after a commit, the issue's other need, is R1252. Origin: [issue 586](https://github.com/sikt-no/graphitron/issues/586).

Terms used throughout. *Owned connections* is the runtime path where the consumer hands each request a `ConnectionSource` and Graphitron leases connections from it, creates the `DSLContext` over each, and owns each mutation field's transaction (`runtime.newGraphQL(schema)` with `Graphitron.newOwnedExecutionInput(source, ...)`). The *escape hatch* is the other path, where the consumer passes its own `DSLContext` per request (`Graphitron.newExecutionInput(dsl, ...)`) and so owns its `Configuration`. A *lease* is what the source's `acquire(key)` returns: the connection, its release, and the *session handle*, a typed value of the consumer's class named by `<sessionState><handle>` that `$session` bindings in `argMapping` read.

The consumer in the issue (FS admissions, "opptak") reads the signed-in applicant from the context's data in services (`Sokerinnlogging.festTil(ctx)` puts it there) and relies on jOOQ listeners. On owned connections neither reaches the context today; its spike keys the login on the leased `Connection` instead.

## What owned connections offer today

Facts the plan rests on, each checked against the tree:

* **One mint, written twice.** The carrier (`OwnedConnections`, emitted by `ConnectionRuntimeClassGenerator.ownedConnections`) mints each connection key's context in `entryFor`, inside one `computeIfAbsent`: `DSL.using(pinned.connection(), pinned.dialect(), pinned.settings())`, then `dsl.configuration().set(provider)` with a fresh `GraphitronTransactionProvider`, then, in a handle build, `dsl.configuration().data(SessionIdentityRows.HANDLE_DATA_KEY, pinned.handle())`. The fresh connection an `@outbox(on: ERROR)` field's failure messages are written on is minted the same way, written out a second time in `MutationFieldScopeEmitter` (the failure-message write). The carrier's javadoc calls the binding single-sourced; it is not.
* **Dialect and `Settings` are all a consumer can give.** `GraphitronRuntime` holds a dialect and `Settings` (`Graphitron.runtime(dialect, settings)`), and a lease may carry its own (`Lease.of(connection, handle, dialect, settings, release)`). No listener, data, converter or provider reaches the context.
* **Request identity already has one typed road.** The source is built per request and the handle is the lease's, so the handle carries the request's identity; `$session` and `$session.<member>` bind it to a `@service` or `@condition` parameter (`docs/manual/reference/mojo-configuration.adoc` § Session identity). Code below the service method that holds only the `DSLContext` has no supported read: the handle sits on the configuration's data under the internal `HANDLE_DATA_KEY`, and `OwnedConnections.sessionHandle(dsl, fieldCoordinate)` is the generated guarded read for `$session` call sites, its failure message naming a field.
* **jOOQ copies what a derived configuration inherits.** In jOOQ 3.20.11, `DefaultConfiguration.derive(...)` copies the listener provider arrays and takes a copy of the `data` map, and `set(Settings)`, which both `DSL.using(connection, dialect, settings)` and every `derive` go through, stores `SettingsTools.clone(settings)`. So each context has its own `Settings` and its own data map: a change one request makes to its context's `Settings` or data reaches no other context, and whatever is on a base configuration reaches every context derived from it, including `DSL.using(tx)` inside a `transactionResult`, the context a `transactionControl: SERVICE` service is handed (`GraphitronTransactionProvider.warningAutocommitWrites`, a `deriveAppending`) and the `@outbox` emits.
* **A `TransactionListener` does not see the field's transaction.** jOOQ fires listener events from `DSLContext.transactionResult`; Graphitron opens a mutation field's transaction through the provider's `open()` and closes it through `end(scope, failed)`, so a listener on the configuration sees only transactions code opens through jOOQ, savepoints included. That is why after-commit work is its own item, R1252.

## User documentation (draft)

The first client of the design. It goes into `docs/manual/reference/runtime-api.adoc` § Consumer hooks on `GraphitronRuntime` (as a section beside the hooks: a value, not a callback) and the owned-path paragraphs of `docs/architecture/reference/runtime-extension-points.adoc`.

> **Your jOOQ configuration on the owned path.** Give the runtime the `Configuration` you would have built a `DSLContext` from:
>
> ```java
> var base = new DefaultConfiguration()
>     .set(new QueryMetricsListener())
>     .set(new AppRecordMapperProvider());
> var runtime = Graphitron.runtime(SQLDialect.POSTGRES, settings).withConfiguration(base);
> ```
>
> Every context Graphitron creates over a leased connection is derived from it, so its listeners, converters, providers and data reach every statement Graphitron runs and every context your services are handed, transactions included. Graphitron supplies what owned connections own: the connection (your lease's), the transaction provider, and the dialect and `Settings` (the runtime's, or the lease's own). Leave those unset on the base: `withConfiguration` refuses a base that sets a connection or a `DataSource`, a transaction provider, or a dialect or `Settings` other than the runtime's. Everything else is yours, as on the escape hatch, including a converter or `VisitListener` that changes what Graphitron's SQL means. Each context gets its own copy of the base's data and `Settings`, so nothing one request changes reaches another. The base is application-wide; a value that belongs to the request belongs in your session handle.
>
> A `TransactionListener` on the base sees the transactions code opens with `transaction(...)`, savepoints included; it does not see the transaction Graphitron opens for a mutation field.
>
> **Reading the session handle from a context.** In a build whose `<sessionState>` names a `<handle>`, `Graphitron.sessionHandle(ctx)` returns the handle of the connection `ctx` runs on, typed as your handle class: the value `$session` bindings receive. At a `@service` or `@condition` method bind `$session` or `$session.<member>` in `argMapping`; use `sessionHandle` from code further down that holds only the `DSLContext`, ideally behind one helper of your own:
>
> ```java
> static Innlogging innlogging(DSLContext ctx) {
>     return Graphitron.sessionHandle(ctx).innlogging();
> }
> ```
>
> It throws `IllegalStateException` on a context Graphitron did not create (the escape hatch) and on one whose lease carried no handle. The handle is one object per connection, shared by every context derived for it, so a value the request must change after the lease (an applicant provisioned on first write) is a mutable member of your handle.

## Plan

* **`withConfiguration`.** `GraphitronRuntime.withConfiguration(Configuration base)` returns a copy, as `withFetcherErrorLog` does; the copy constructor carries the field like the other withers. The check runs there, once, at wiring, and throws `IllegalArgumentException` naming what the base sets: a connection provider other than jOOQ's `NoConnectionProvider`, a transaction provider other than the default jOOQ yields when none is set, a dialect other than `SQLDialect.DEFAULT` or the runtime's, or `Settings` equal neither to jOOQ's defaults nor to the runtime's.
* **The check and the mint name the same values.** The values the check refuses are exactly the values the mint sets on every context: the connection, the dialect, the `Settings`, the transaction provider and, in a handle build, data under `HANDLE_DATA_KEY` (a base carrying that key would otherwise answer `$session` for a lease with no handle). The generator holds them as one list, `ConnectionRuntimeClassGenerator.MintedValue`, that emits both the mint's statements and the check's arms, so a value the mint sets through the list is refused at wiring by the same entry. That the mint sets nothing outside the loop is held by review of that one method, not by a check. Everything else on the base is the consumer's to break, as on the escape hatch; that is the stated basis for the list ending there. `Settings` needs no extra guard: jOOQ clones it on `set` and on `derive` (above), so the runtime's instance never reaches a context.
* **One mint method.** The carrier gains one private method that turns a `PinnedConnection` into its `DSLContext`, and both sites call it: `entryFor` and the failure-message write `MutationFieldScopeEmitter` emits. A runtime given no base holds an empty `DefaultConfiguration`, so the mint has one path: `runtime.configuration().derive()`, then each listed value set on it (the lease's connection, the dialect and `Settings` `PinnedConnection` already resolved, the lease's else the runtime's, the transaction provider, the handle under `HANDLE_DATA_KEY`). A listener of Graphitron's own goes on with `setAppending`, so the base's listeners and Graphitron's both run; none exists yet, R1129 adds the first. The carrier's "single-sourced" javadoc becomes true.
* **`Graphitron.sessionHandle(DSLContext)`.** On the facade (`GraphitronFacadeGenerator`, beside `requestRejection`), emitted only where `SessionIdentityRows.handle()` names a handle, returning that type. It reads `HANDLE_DATA_KEY` through the same guarded read the `$session` call sites use, refactored so the read takes the failure message: the call sites keep theirs, naming the field, and the facade's names the escape hatch and a lease without a handle.
* **Nothing per request.** No hook runs per request, so nothing here can fail a request, and the request's `GraphQLContext` does not reach the carrier for this item. R1129 adds it for its hook.
* **Coexistence with R1129.** R1129 installs a provider-owned `ExecuteListener` on the connection's configuration; it is one of Graphitron's own, appended by the mint method after the base's listeners. No `depends-on` edge: whichever lands second puts its listener through the mint method the other wrote.
* **Passages this changes.** `runtime-extension-points.adoc` § Complementary Technologies says a `Configuration` is "configured once per app and shared by every `DSLContext` you return from `getDslContext`", and its jOOQ Configuration and ExecuteListener sections describe only the escape hatch; each gains the owned path through `withConfiguration`. § Instance `@service` holders says `Configuration.data(key)` values are "written by your `getDslContext` implementation"; on the owned path application data comes from the base and the request's from `Graphitron.sessionHandle`. `mojo-configuration.adoc` § Session identity gains the facade read beside the `$session` bindings.

## Tests

Unit tier, generator tests in `graphitron` that compile the emitted classes:

* `ConnectionRuntimeClassGeneratorTest`: `withConfiguration` refuses a base with a `DataSource`, with a connection, with a transaction provider, with another dialect, with other `Settings` and with data under the handle key, each naming what it found, and accepts a base carrying listeners, providers and data; the refusal test is parameterized over `MintedValue` with an exhaustive switch, so a value added to the list fails to compile there until it says how a base sets it.
* `OwnedConnectionsGeneratorTest`: a minted context carries the base's `ExecuteListener` and data beside Graphitron's transaction provider and the handle; a context minted after another changed its `Settings` in place has the runtime's; a lease's own dialect and `Settings` win over the runtime's with a base present.
* The facade's `sessionHandle` is emitted only in a handle build, typed as the handle class.

Execution tier, in `graphitron-sakila-example` beside `MutationScopeExecutionTest` and `TransactionProviderExecutionTest`:

* A base `ExecuteListener` records the statements of a query, of a mutation with `@outbox` (the emit included), of a `@service` inside a `transactionResult` it opens, and of a `transactionControl: SERVICE` service; that service's autocommit-write warning still fires.
* A value on the base's data is read by a query `@service` and inside a mutation `@service`'s `transactionResult`.
* `Graphitron.sessionHandle(ctx)` returns the lease's handle from a query `@service` and from inside a `transactionResult`; in the multi-tenant fixture (`TenantFanOutExecutionTest`, the fan-out over the same `multitenant` schema) each key's context answers its own lease's handle, the one its `$session` binding receives; on an escape-hatch context it throws.
* The fresh connection a field's `@outbox(on: ERROR)` messages are written on is derived from the base: its listener records the message write.

Compilation tier: the sakila example compiles the emitted runtime and facade at `<release>17</release>`.

The execution cases sit in a new `OwnedConfigurationExecutionTest`, the fresh-connection case in `OutboxFailureExecutionTest` beside the cases that kill a session. `graphitron-sakila-service` cannot name the generated facade, so its `ContextProbeService` records the contexts a service was handed under a marker (or, for the fan-out child, a token each batch mints) and the test reads them; no shared state is set, so no resource lock is needed.

## Open questions

* **"One road for request data" is not written anywhere.** This design keeps request data on the session handle and puts only application-scoped configuration on the base. If Alf or Filip want that as a rule, it lands in `runtime-extension-points.adoc` § Session identity through `<sessionState>`; until then it is a choice this item makes.
* **The reporter's handle.** Whether everything `Sokerinnlogging` needs is in the handle, and whether the value changes during a request (then it is a mutable member of the handle). Asked on the issue.

## Other solutions we've considered

* **A per-mint customizer on the runtime, handed the request's `GraphQLContext` and the handle** (this item's earlier shape). It let services keep reading `ctx.data(...)` unchanged, but it was a second per-request road beside the handle: the example copied the typed handle back out under an untyped key, values written inside a transaction needed a mutable-holder caveat, and it cost the request in the carrier, consumer code run on every lease, a per-request refusal and a throwing hook that had to fail closed against the runtime hooks' rule. The base configuration plus a typed handle read carries the same two needs with a wiring-time check and no per-request code; the consumer's cost is that its read helper calls the generated facade, in one place.
* **A per-lease customizer the source attaches.** Request-scoped by construction, but `ConnectionSources.mounting` builds its leases itself and would need a variant, an application listener would be re-attached on every lease, and request data would still be a second road beside the handle.
* **Documenting `HANDLE_DATA_KEY`.** An untyped read of an internal key; the facade read is typed and fails with a message.
* **The consumer's shim: key the login on the leased `Connection`.** Works today, but leans on connection identity and on a table the consumer must clear on release.
* **A `contextArgument` for request data.** contextArguments already reach `@service` parameters, as `$session.<member>` does; the gap is code below the service method.

## Architect consultation

`principles-architect` was consulted on the earlier draft by the coordinating session; the points bearing on this item and what was done with each:

1. **The request-data half is a second per-request road beside the session handle; prefer a base `Configuration` with a wiring-time check and a public typed `sessionHandle(DSLContext)`.** Adopted. The customizer is gone, the base and the facade read replace it, and the weighing is under Other solutions. The unwritten "one road" rule is raised as an open question for Alf and Filip rather than written into a page.
2. **The refusal list is a hand-kept enumeration checked in production, and `Settings` may leak through a shared mutable instance.** Adapted. The check moves to wiring, and its list is tied to the mint by being one list in the generator that emits both. `Settings` was checked against jOOQ 3.20.11: `set(Settings)` and `derive` clone it, so no guard is needed and the plan says why. Converters, `RecordMapperProvider` and `VisitListener` are stated as the consumer's to break, as on the escape hatch.
3. **Split after-commit out; it shares the provider's scope state with R1129.** Adopted: R1252 carries it, depending on R1129.
5. **Restate the "a hook that throws never fails the request" rule by what a hook decides instead of adding an exception.** No longer applies here: this item adds no hook that runs per request, so it neither fails a request nor needs an exception to the rule. R1252 carries the restatement.

Kept as the architect found them clean: Graphitron's listeners appended after the consumer's, and folding the two mint sites into one. The per-connection-not-per-field scope point is moot now that nothing here is request-scoped.

At take-up (implementing session):

1. **The handle key is a value the mint replaces, so it belongs on the list.** Adopted as `MintedValue.SESSION_HANDLE`, in handle builds.
2. **Keep the list dumb; give the runtime an empty base so the mint has one path.** Adopted: an enum whose entries carry the same three things, and an empty `DefaultConfiguration` default (jOOQ 3.20.11 checked: `derive` plus `set(connection)` builds the same `DefaultConnectionProvider` `DSL.using` does).
3. **The mint is a private instance method on the carrier, taking the provider; the dialect and `Settings` decision stays in `PinnedConnection`.** Adopted.
4. **Compose both failure messages on the carrier.** Adopted: a private guarded read taking the message, `sessionHandle(dsl, fieldCoordinate)` for call sites and `sessionHandle(dsl)` for the facade.

Before handover:

1. **The item text described the dropped shape.** Fixed above (five values, one mint path, the fan-out test's class).
2. **The docs stated the open "one road for request data" rule.** Restated as fact (one base serves every request; code holding only the context reads the request's identity through the handle); the rule stays an open question.
3. **A static probe with a resource lock, never restored.** Replaced with contexts recorded under a key only the asking test uses, so no lock.
4. **"Nothing after the loop sets a value" has no enforcer.** Labelled review-only in the plan and in `MintedValue`'s javadoc.

## Reviewer findings
