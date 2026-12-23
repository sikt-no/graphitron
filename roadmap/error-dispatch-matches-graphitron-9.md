---
id: R1167
title: "Error-channel dispatch routes every throw where Graphitron 9 routed it"
status: In Progress
bucket: dx
priority: 3
theme: error-channel
depends-on: []
created: 2026-11-11
last-updated: 2026-12-23
---

# Error-channel dispatch routes every throw where Graphitron 9 routed it

## Goal

A schema that ran on Graphitron 9 has each exception its services and mutations throw claimed, on Graphitron 10, by the handler that claimed it on Graphitron 9, so it lands in the same `@error` member with the same `message:`. A database error (jOOQ's `DataAccessException`, or the driver's `SQLException` where nothing wrapped it) is offered to the `DATABASE` handlers and only then to the `GENERIC` ones; any other exception is offered to the `GENERIC` handlers only. Within each kind the schema's declared order decides, as it did on Graphitron 9. Today Graphitron 10 walks every handler in one declared order, so a broad `GENERIC` catch-all declared ahead of a `DATABASE` member silently takes the database errors that member used to get, and a `DATABASE` member can claim a service's own exception that Graphitron 9 offered only to `GENERIC` handlers.

This item covers the throws Graphitron 9 routed through a handler. The throws Graphitron 9 handed to consumer code instead (an unclaimed `DataAccessException`, every `IllegalArgumentException`) reach their Graphitron 9 member through R1171 (`error-channel-default-member`), which depends on this item and inserts a default member into the order fixed here. Until it lands, an application that relied on that consumer code, which every Graphitron 9 application did, still answers those throws differently. One group stays out by decision: what a mutation field throws after its write has committed reaches no handler on Graphitron 10 (divergence (h)).

Who handles a throw at each step on Graphitron 9.4 and on Graphitron 10, and where this item and R1171 act: [Error Dispatch, 9 to 10](https://claude.ai/artifact/4u5ReGFuvTTtvHCU5NxdBp). It was drawn on 2026-11-12, before the `SQLException` half of the rule.

The schema below follows the catch-all the error-channel how-to recommends for consumers moving from Graphitron 9, placed in a union beside a database member taken from the sakila example (`FilmRentalRateOverflow`):

```graphql
union UpdateFilmError = UgyldigInput | FilmRentalRateOverflow

type UgyldigInput @error(handlers: [
    {handler: GENERIC, className: "java.lang.IllegalArgumentException"},
    {handler: GENERIC, className: "java.lang.RuntimeException",
     description: "Operasjonen kunne ikke utføres."}
]) { path: [String!]! message: String! }

type FilmRentalRateOverflow @error(handlers: [{
    handler: DATABASE, sqlState: "22003", matches: "rental_rate",
    description: "The rental rate is too large"
}]) { path: [String!]! message: String! }
```

A rental rate that overflows its column reaches the service as jOOQ's `DataAccessException` around the driver's `SQLException`. Graphitron 9 answered `FilmRentalRateOverflow` with "The rental rate is too large". Graphitron 10 today answers `UgyldigInput` with "Operasjonen kunne ikke utføres.", because `RuntimeException` is declared first and `DataAccessException` is one. After this item it answers as Graphitron 9 did, and the union can be written in either member order.

The requirement is Alf's ruling of 2026-11-11: error-channel dispatch is backwards compatible with Graphitron 9. This item reads that as "every throw Graphitron 9 put into a payload through a handler lands in the same `@error` member, through the same handler, on Graphitron 10"; R1171 extends the reading to the throws Graphitron 9 put into a payload through consumer code. The places this item deliberately does not follow Graphitron 9 are listed under "Divergences", each with its reason. Alf ruled the three that needed a ruling on 2026-11-11: the compatibility ruling does not reach throws Graphitron 9 left at the top level (a), `message:` keeps Graphitron 10's reading (c), and `path:` is the response path (d). He had decided (h) on 2026-12-15, with the early commit. (b) is deferred to R1171, and (e), (f) and (g) are this plan's, each a case no Graphitron 9 schema is known to meet.

The plan was revised on 2026-11-11 against the first Graphitron 9 consumer studied, recorded under "First-client evidence": its schemas showed that the second phase the earlier plan gave every throw reproduces nothing Graphitron 9 did for a non-database exception, and that the in-payload shape Graphitron 9 produced through consumer code needs its own declared member rather than a `GENERIC` catch-all.

## Glossary

- *Channel*: what a producer field (a `@service` field, a payload-returning `@mutation`, or a payload-returning `@routine` write) catches into: the payload's errors field and the `@error` types it lists.
- *Handler*: one entry of an `@error` type's `handlers:` argument. Its *kind* is `GENERIC`, `DATABASE` or `VALIDATION`.
- *Outer exception*: the exception a fetcher caught, past the wrappers a future puts around it. *Database error*: a throw whose outer exception is an `org.jooq.exception.DataAccessException` or a `java.sql.SQLException`, or a subclass of either.
- *Dispatch*: choosing, for one thrown exception, the handler that claims it, and so the member it lands in.

## What Graphitron 9 did

Read from the v9.3.0 tag (`graphitron-common`, `no.sikt.graphql.exception`) and checked against the 9.4.4 sources published to the internal package registry, which is the version the first consumer builds against. 9.4.4 dispatches exactly as 9.3.0; it adds `NoRowsAffectedException` (see "User documentation" for its Graphitron 10 replacement) and per-item batch failures (`PartialBatchFailureException`, which Graphitron 10 has no counterpart for and the first consumer does not use).

- `SchemaBasedErrorStrategy.handleException` unwraps one `CompletionException`, checks that the exception it then holds (the *outer* exception) is an instance of some class registered for the operation, and branches on the outer exception's own type: `ValidationViolationGraphQLException` and `IllegalArgumentException` go to methods the consumer wrote, a `DataAccessException` goes to the operation's `DATABASE` mappings only, and anything else goes to its `GENERIC` mappings only. The registered classes (`ExceptionStrategyConfigurationGenerator`) are `DataAccessException` when the operation has a `DATABASE` handler, each `GENERIC` handler's class, and `ValidationViolationGraphQLException` and `IllegalArgumentException` when `recordValidation.schemaErrorType` is among the operation's errors.
- An outer `DataAccessException` that no `DATABASE` mapping matched went to the consumer's `createDefaultDataAccessError`, which built an error in the payload; the method is abstract, so every application had one. A `DataAccessException` in an operation that registered it therefore always landed in the payload, never at the top level.
- `ExceptionToErrorMappingProviderGenerator` builds each of those two lists in union-member order, then `handlers:` order, keeping only handlers of the list's kind. `SchemaErrorMapper` takes the first mapping that matches. `GenericExceptionMatcher` walks the cause chain for an instance of its class; `DataAccessMatcher` reads `sqlState` and `code` off the first `SQLException` under the `DataAccessException` (`getCause(SQLException.class)`) and tests `matches:` against the messages of the `DataAccessException` links of the chain.
- So a `GENERIC` handler never saw an outer `DataAccessException`, and a `DATABASE` handler never saw any other outer exception. Within one kind, declared order decided, and a broad handler declared first hid a narrow one declared after it.
- `message:` was the claiming handler's `description:`, or else the outer exception's `getMessage()`; `path:` was `[fieldName]`.

## Today

`ErrorMappingsClassGenerator` emits one `Mapping[]` per channel, `concat(ByType.A, ByType.B, ...)`, with both kinds mixed in declared order. `ErrorRouter.claim` walks it mapping by mapping, each over the cause chain, and the first match wins. Two emitted methods re-derive the claiming handler afterwards, through `ErrorRouter.matchesSource`, and must agree with dispatch: the *type choice* `ErrorMappings.typeOf<Container>` (`ErrorMappingsClassGenerator.buildTypeChoiceMethod`), which answers the `@error` member a source belongs to, and `<ErrorType>Fetchers.messageOf` (`ErrorTypeFetcherClassGenerator.messageOfMethod`), which walks the type's own handlers for the `description:`. Each has two callers: the response (the schema's type resolver, and the `message` fetcher) and the companion method of an `@outbox(on: ERROR)` message that names `$error`, which writes the claimed error into the outbox after the rollback. All three take a type's handler order from `GraphitronType.ErrorType.handlers()`. Member order has two sources: the channel table reads it from the store (`ErrorChannelRelation.membersByOutcome`), the type choice from the model's `participants()`.

`claim` starts its walk at the exception the fetcher caught. On a batched producer that is a `CompletionException`: the `.exceptionally` arms of `FrameEmitter`'s two child frames receive the wrapper `CompletableFuture` and DataLoader put around the throw (`GraphQLQueryTest.splitQueryConnection_negativeFirst_surfacesClientErrorThroughAsyncArm` pins the wrapping for the arm without a channel).

A database error reaches `claim` in two shapes. A statement that fails raises jOOQ's `DataAccessException` around the driver's `SQLException`. Two throws arrive as the `SQLException` itself: a `@service` method that declares `throws SQLException`, which the build accepts when the channel has a `DATABASE` handler (`CHECKED_EXCEPTION_UNHANDLED`), and a refused commit. `OwnedConnections.commitWrite` (`MutationFieldScopeEmitter.commitWrite`) commits a mutation field's write before its payload is read, and when the database refuses (a deferred constraint, a serialization failure, a transaction it had already aborted) it throws the driver's exception unwrapped, for the fetcher's catch arm to route. The same refusal on a transaction the consumer owns is a `DataAccessException` ("Could not commit transaction", `GraphitronTransactionProviderGenerator`), as it was on Graphitron 9, where jOOQ ran the transaction. Today a `DATABASE` handler claims both shapes, and a `GENERIC` catch-all on `RuntimeException` claims the wrapped refusal and misses the bare one, since `SQLException` is a checked exception.

Before it walks anything, `claim` declines three throws, and this item leaves all three as they are: a request rejection, a failed outbox emit, and whatever a mutation field throws once its write has committed (`OwnedConnections.isWriteCommitted`; see divergence (h)).

Three routes differ from Graphitron 9 as a result. Each was reproduced on 2026-12-23 against the emitted router, as were the two answers for a bare `SQLException` above:

1. An outer `DataAccessException` goes to a `GENERIC` handler declared before the `DATABASE` handler that matches it, when the `GENERIC` class is `DataAccessException` or a supertype (`RuntimeException`, `Exception`, `Throwable`), or a class anywhere in its cause chain. The goal's example is this route.
2. Any other outer exception whose cause chain holds an `SQLException` can go to a `DATABASE` handler, which Graphitron 9 never offered it to. A service throwing its own `KontraktBruddException` around a `DataAccessException`, with a `GENERIC` member for `KontraktBruddException` declared after a bare `DATABASE` member, got the `GENERIC` member on Graphitron 9 and gets the `DATABASE` member today; with no `GENERIC` member that matches, it went to the top level on Graphitron 9 and gets the `DATABASE` member today.
3. A throw that reaches `claim` inside a `CompletionException` is offered wrapper first, and `CompletionException` is a `RuntimeException`. A `GENERIC` handler on `RuntimeException` or wider therefore claims the wrapper itself: without a `description:`, `message:` reads the wrapper's text ("pkg.Cause: text"), and the type's extra fields are read off the wrapper, not off the author's exception. Graphitron 9 unwrapped before it matched anything. Only producers below the root are batched, and Graphitron 9 had none, so no Graphitron 9 schema sees this route change; it is fixed here because the rule below needs one definition of the outer exception, and a walk that starts somewhere else is a second one.

The same mixing reaches `message:` within one type: a type with `GENERIC RuntimeException` (description A) declared before `DATABASE sqlState 22003` (description B) answers A for an overflow today and answered B on Graphitron 9.

## The rule

The *outer* exception of a throw is the exception the fetcher caught, past every leading `java.util.concurrent.CompletionException` or `ExecutionException` that has a cause. The throw is a *database error* when its outer exception is an `org.jooq.exception.DataAccessException` or a `java.sql.SQLException`, or a subclass of either.

Dispatch walks one order: the channel's `DATABASE` handlers, only for a database error; then its `GENERIC` handlers. The first handler that claims wins.

- `DATABASE` is scoped to database errors and `GENERIC` is the tail every throw reaches. An outer exception of any other class is never offered to a `DATABASE` handler, whatever its cause chain holds.
- Within each kind, declared order: the channel's `@error` types in member order, then each type's `handlers:` in array order.
- A `GENERIC` handler is tried against the cause chain from the outer exception down, and claims the first link that is an instance of its class and passes its `matches:`.
- A `DATABASE` handler is offered one link: the first `SQLException` in the chain from the outer exception down, the outer exception included, which below a `DataAccessException` is the one Graphitron 9's `DataAccessMatcher` read. Its `sqlState` and `code` are read off that link, and its `matches:` reads the messages from the outer exception down to it.
- The wrappers above the outer exception are never offered to a handler, and no message of theirs is read.
- `VALIDATION` runs before the service and never enters dispatch; nothing about it changes. Nor does what `claim` declines before it dispatches.
- A refused commit is a `DataAccessException` around the driver's exception on every path, so a `GENERIC` catch-all on `RuntimeException` or `DataAccessException` claims it where no `DATABASE` handler does.

Every throw that Graphitron 9 put into a payload through a handler is claimed by the handler Graphitron 9 chose, outside the narrow cases divergences (e), (f) and (g) name and the throws (h) takes out of dispatch. For a non-database exception the order is Graphitron 9's `GENERIC` list. For a database exception the `DATABASE` part is Graphitron 9's `DATABASE` list, and the `GENERIC` part only ever claims a throw no `DATABASE` handler claimed, which Graphitron 9 handed to `createDefaultDataAccessError`. Graphitron 10 keeps that `GENERIC` part because its own schemas claim database errors with `GENERIC` handlers on a `DataAccessException` subclass (the sakila example's `RentFilmConstraintViolation` and `FilmCreateConstraintViolation`, on `IntegrityConstraintViolationException`). R1171 inserts its default member between the two parts, which gives such a throw the member Graphitron 9 gave it.

`message:` and `__typename` follow from the claim: the type is the one that declares the handler that claimed, and `message:` is that handler's `description:`, or the claimed exception's own message where it has none.

## Divergences

Each is a place where a Graphitron 9 schema can see a different answer. The implementation records each in a new history page (see "User documentation") with its reason, and each has a test asserting the direction taken, (h)'s being the early commit's own (`OutboxFailureSettleTest.aFailureAfterTheEarlyCommit_rollsBackOnlyTheReads_writesNoMessage_andIsNotClaimed`).

- **(a) Wrapped exceptions are claimed.** Graphitron 9 offered an exception to handlers only when the outer exception was an instance of a class registered for the operation, so a `FooException` inside an unregistered wrapper became a top-level error even with a `GENERIC` handler for `FooException`. Graphitron 10 claims it through the cause chain, and a client that saw a redacted top-level error sees a typed payload error. Every throw this changes went to the top level on Graphitron 9, so the reading of the ruling above does not require reproducing it. **Ruled by Alf, 2026-11-11: kept.** The compatibility ruling does not cover throws Graphitron 9 left at the top level, and the handler was written to claim that exception. Graphitron 9's registered-class gate is therefore not reproduced on either side.
- **(b) Throws Graphitron 9 handed to consumer code.** Graphitron 9 called consumer-written methods for an unclaimed outer `DataAccessException` (a default error in the payload), for every `IllegalArgumentException`, and for validation exceptions. **Deferred to R1171**, which gives the first two a declared default member placed in the order this item fixes. Until it lands an unclaimed database error is redacted at the top level, and an `IllegalArgumentException` goes to the `GENERIC` handler that matches it, where Graphitron 9 handed every one to the consumer's method whatever the handlers said. Validation exceptions already have their Graphitron 10 counterpart in `VALIDATION` handlers.
- **(c) `message:` without `description:` reads the claimed exception.** Graphitron 9 read the outer exception's `getMessage()`. For a `DATABASE` handler that is jOOQ's message, which carries the SQL statement; Graphitron 10 reads the driver's `SQLException`. For a `GENERIC` handler that matched a cause, Graphitron 9 read the wrapper's message. **Ruled by Alf, 2026-11-11: kept.** Reproducing Graphitron 9 sends SQL text to clients, and `FetcherErrorResponse.matchedMessage` can still rewrite the text. The protection does not reach a `GENERIC` handler whose class is `DataAccessException` itself: it claims jOOQ's exception, and without `description:` its `message:` is jOOQ's text, SQL statement included, and at Oracle the column values the first consumer's own code says can carry a national identity number. That is the shape `migrating-from-legacy.adoc` recommends today for replacing `createDefaultDataAccessError`; the how-to says to pair it with `description:` or `matchedMessage`, and R1171 replaces the advice.
- **(d) `path:` is the response path.** Graphitron 9 answered `[fieldName]`; Graphitron 10 answers the response path, which uses the field's alias and carries list indexes. The two agree for an unaliased root field, the only place Graphitron 9 had a channel. **Ruled by Alf, 2026-11-11: kept** for the aliased case too; the response path is what GraphQL clients address. (Graphitron 9's own `handleIllegalArgumentException` already received the response path, and the first consumer answered with it.)
- **(e) The outer exception is found past any depth of wrappers.** Graphitron 9 removed one `CompletionException` and never an `ExecutionException`, so a `DataAccessException` inside two wrappers went to its `GENERIC` list only, where here it reaches the `DATABASE` handlers. Graphitron 9 had channels only on root fields, whose fetchers do not wrap a throw twice, so no Graphitron 9 schema is known to see this. Kept: one definition of the outer exception.
- **(f) `matches:` on a `DATABASE` handler reads more messages.** Graphitron 9 read the messages of the `DataAccessException` links of the chain; here it reads every link from the outer exception down to the claimed `SQLException`, which adds the `SQLException`'s own message (already part of jOOQ's) and the messages of non-jOOQ links between. A handler that matched on Graphitron 9 still matches, and one that did not can match only on text that appears in no jOOQ message. Kept: narrowing it would add a class test to a read that is otherwise one walk.
- **(g) A bare `SQLException` is a database error.** Graphitron 9 offered an outer `SQLException` to its `GENERIC` list only, since it is no `DataAccessException`; here it goes to the `DATABASE` handlers first. No Graphitron 9 schema is known to see this: jOOQ wrapped every failure of its own, and Graphitron 9 called services through a `java.util.function.Supplier` (`ServiceDataFetcherHelper.load`), so a method declaring `throws SQLException` did not compile there. Kept: the build already takes a `DATABASE` handler as covering such a method, and Graphitron 9's order would leave the handler it asked for unable to claim.
- **(h) What a mutation field throws after its write has committed reaches no handler.** Graphitron 9's strategy received every throw of the operation. Graphitron 10 commits the write before it reads the payload, and an error after that is redacted, or surfaced as a client error, at the field's path: an error list would describe a write that stands. **Decided by Alf, 2026-12-15**, with the early commit; `runtime-extension-points.adoc` states it under "Transactions on the owned-connection path". It applies where Graphitron owns the transaction, and this item changes nothing about it.

Graphitron 10 also gives a channel to fields below the root, which Graphitron 9 did not have at all; that is additive and not a divergence.

## Relation to the shadowed-handler diagnostic

R1165 (`error-handlers-ordered-by-narrowness`), which sorted handlers narrowest-first, was discarded on 2026-11-11 on Filip's ruling: it answered differently from Graphitron 9 for any schema declaring a broad handler before a narrower one of the same kind. What replaces it is R1168 (`shadowed-error-handler-is-reported`): declared order is kept within each kind, as here, and a handler that an earlier handler of the same kind shadows is reported, as a warning or an error. R1168 depends on this item, since the order it judges "earlier" by is the one this item defines; this item needs nothing from it. Its conclusion that no handler shadows one of the other kind holds under the rule here: every `DATABASE` handler is reached by a database error, and every `GENERIC` handler by its class thrown inside a wrapper that is no database error. Some of what it says about this item's rule and store read is older than this plan; "Roadmap entries" lists what to amend when this item lands, and its own pickup check covers the rest. R1171, like R1168, describes a database error as an outer `DataAccessException` only, and settles in its own Spec whether its default takes an unclaimed bare `SQLException`.

The first consumer's schemas already carry handlers that an earlier one of the same kind shadows, and two exact duplicates that `ERRORS_FIELD_HANDLERS_REPEATED` rejects; they are listed under "First-client evidence" as input for R1168's choice between warning and error.

## Implementation

The plan has three moves. The emitter of the dispatch tables is rewritten over the store and becomes the only code that knows a handler's kind and order. `claim` applies the rule and records which handler claimed. The readers read that record instead of working the claim out again.

**The mappings class is emitted from the store.** `ErrorMappingsClassGenerator` reads the classified model, and an emitter that does is replaced, not extended (`docs/architecture/explanation/pipeline-overview.adoc`, "The strangler frame"). Its successor is a pair in `no.sikt.graphitron.emit`, `ErrorMappingsEmitter` and its private query `ErrorMappingsQuery`, which writes the same class at the same address; the names other emitters spell it by (`mappingsClass`, `channelConstantName`, `typeChoiceMethodName`) move with it. No relation is added: the order is an `ORDER BY` over facts the store holds. This is the open node "The `@error` handlers are stated" of R1228 (`emitters-read-the-store`), as far as the emitted tables go.

- The query answers three things:
  - per `@error` type of the graph, channel or no channel, its handlers in array order with their content, a `VALIDATION` one as the bare fact that the type has it: `graphitron_ast_error_handler_entry` (kind, `position`) with `graphitron_ast_error_generic_handler_entry` and `graphitron_ast_error_database_handler_entry`, joined to the type through its `@error` application in `graphql_directive_application`, as `ERRORS_FIELD_HANDLERS_REPEATED` joins them;
  - per outcome type, its errors field's members in match order, the read `ErrorChannelRelation.read` makes today. `membersByOutcome` leaves that record, which keeps `outcomeByProducer`;
  - per union or interface whose members are all `@error` types, its members, whether or not an errors field lists it: the population `GraphitronSchemaClassGenerator.isErrorOnlyPolymorphic` answers and the type resolver's wiring keeps asking, so a narrower one would not compile.

  Members are ordered as `ErrorChannelRelation.read` orders them: a union's by position, an interface's by name. `graphitron_type_member.position` on an interface's row is the interface's place in the implementing type's list, which orders nothing here.
- `TypeBuilder` strips each handler argument and treats a blank one as absent, and the store holds the text as written. The query strips the same way as it maps its rows, so `description: " "` still reads the exception's own message.
- What the walk refuses about a handler (a `GENERIC` one without a class, `sqlState` beside `code`, a class that is no `Throwable`) stays with `TypeBuilder` and stops the run before anything is emitted; a row that breaks one of those rules all the same throws in the emitter, where today an unusable class name is emitted as `Object`. Making those stored defects and deleting `ErrorType.Handler` is the rest of R1228's node, not this item: `ErrorChannel.hasValidationHandler` and `TypeBuilder` still use it.
- A run without a store (`EmitPlan.produce` with none, which only test harnesses do) emits the class with no tables, as its channel tables are missing there today.

**The tables.** `ErrorRouter` gains `Handlers`, a small final class holding a container's name and a `database` and a `generic` array of `Mapping`, and a static `of(String container, Handlers... members)` that concatenates each array over the members in order. The *container* is what an errors field lists: a union or an interface of `@error` types, or one `@error` type alone. `ByType.X` becomes the `Handlers` of `@error` type X, each array in `handlers:` order, and a channel's constant, under the name it has today, is `Handlers.of("UpdateFilmError", ByType.A, ByType.B)` over its errors field's members in match order. Per kind that is member order, then array order, which is the rule, so no emitter sorts by kind and no index into another list is written anywhere. `Mapping` gains `errorType()`, the SDL name of the type that declares it. `concat` goes.

**Dispatch** (`ErrorRouterClassGenerator`):

- *One definition of the outer exception.* `failureOf` exists: it strips the leading `CompletionException` and `ExecutionException` links that have a cause, and the unmatched path already reports by it. `claim` calls it. Handed a chain of nothing but wrappers it answers the innermost one.
- *One classifier.* `outerKind(Throwable outer)` answers an emitted enum: `DATABASE_ERROR` for a `DataAccessException` or an `SQLException`, otherwise `OTHER`. It is an enum and not a boolean because R1171 adds `ILLEGAL_ARGUMENT`.
- *One search for the driver's exception.* `firstSqlException(Throwable from)` is the first `SQLException` from `from` down, `from` included, or `null`. `describe` already runs that loop inline to log a database failure; it is extracted and both call it.
- *The walk.* `claim` takes the channel's `Handlers`. After its three declines it takes the outer exception once and, for `DATABASE_ERROR`, offers `firstSqlException(outer)`, and only it, to each `database` mapping in turn; then, for either kind, it walks the `generic` array over the cause chain from the outer exception down. The outer exception stands wherever `thrown` stands for the root of the match today: the start of the walk and the first argument of `Mapping.match`, which a `DATABASE` handler's `matches:` reads messages down from. `markFieldFailed`, the declines and `FetcherErrorLog.matched` still receive `thrown`, and `markFieldClaimed` the claimed link. Its javadoc, `Mapping`'s and the mappings class's state the rule in place of "source-declaration order".
- *The claim is recorded.* `Claims` holds, for each source claimed in the request, the mappings that claimed it and the container each claimed it for, in place of the chain roots it holds today. `recordClaim` takes the mapping and the container's name. `claimedIn(String container, Throwable source, GraphQLContext context)` answers the first mapping recorded for the source in that container, `claimedAs(String errorType, Throwable source, GraphQLContext context)` the first recorded of that `@error` type in any container, and both answer `null` for a source no handler claimed or a null context. The container is part of the key because one exception can be claimed at two fields whose unions share a member: in `T1` alone it is a `T1`, and in `T2 | T1` dispatch may have chosen `T2`. The type alone is enough for the second read, since a type's handlers stand in the same order in every container. The minted references stay as they are. Every claim now allocates the record, where today a claim of the outer exception with no hook configured does not.
- `matchesSource`, `addRoot` and `rootsOf` go: nothing re-checks a handler.

**The readers** answer from the record:

- `ErrorMappings.typeOf<Container>`: for a `Throwable`, the `errorType()` of what `claimedIn` answers for the container. Its arm for a source no handler claimed, a `GraphQLError` resolving to the `VALIDATION` member, stays.
- `<ErrorType>Fetchers.messageOf` (`ErrorTypeFetcherClassGenerator.messageOfMethod`): for a `Throwable`, the `description()` of what `claimedAs` answers for its own type, or the exception's own message where either is missing, handed to `clientMessage` as today. `lastOverrideIndex` and the per-handler branches go, the body no longer depends on the type's handlers, and `TypeUnitCommand.ErrorFetchersUnit` loses its `errorMappings` address.

The record can answer for every source they meet, because every `Throwable` a handler put in an errors list was returned by `claim`: `FrameEmitter.failure` and `ErrorDispatchFragments.outcomeArm` are the only two places that put one there, and an errors accessor on a service's own payload class is never read. What reaches an errors list otherwise is a validation violation, which no handler claimed and which takes the `GraphQLError` arm. One ambiguity remains, narrower than today's: one exception instance claimed twice for one container through two different handlers, which takes two different wrappers around it, answers with the first recorded at both fields. Which is first can depend on the order concurrent fetchers complete in, so the javadoc that says it cannot (`ErrorRouterClassGenerator.buildClaimsHolder`) is corrected and `claim`'s states the case.

**A refused commit is wrapped.** `MutationFieldScopeEmitter.commitWrite` throws a refused commit as `DataAccessException("Could not commit transaction", <the SQLException>)`, the shape and text `GraphitronTransactionProviderGenerator` gives it on a transaction the consumer owns, and drops `throws SQLException`. Without it the rule alone would leave a refused commit to `DATABASE` handlers only: a `GENERIC` catch-all on `RuntimeException` does not cover an `SQLException`. `endedOverTransaction` and `describe` read the cause chain and need no change.

**The callers of `claim`:**

- `FrameEmitter.failure` (every `@service` and routine write) and `ErrorDispatchFragments.outcomeArm`, reached through `ChannelCatchArmEmitter` from `TypeFetcherGenerator.dmlCarrierCatchArm` (the `@mutation` payload carriers), pass the channel's constant as today. `ErrorDispatchFragments.outcomeCatchArm` has no caller and goes.
- Tests spell the parameter or the re-check by hand and follow it: the stubs `emit/stub/ErrorRouter.java` and `emit/stub/ErrorMappings.java`, `ErrorRouterClassGeneratorTest` (the emitted signatures), `OutboxFailureSettleTest` (its reflective `claim`, and `aRefusedEarlyCommit_rollsBack_writesTheMessagesOnce_andThrowsTheCause`, which asserts the bare `SQLException`), and in `graphitron-sakila-example` `ErrorRouterDatabaseMatchesTest`, `ErrorRouterUnclaimedTest` and `SessionHookExecutionTest.errorChannelMapping_neverClaimsARejectedMount`, whose claims-everything mapping goes in the `generic` array so its control still claims. `OutboxFailureCompanionTest` hands a companion an `SQLException` no handler claimed; it calls `claim` first.

**Store rules.** None change. `ERRORS_FIELD_HANDLERS_REPEATED`, which refuses two handlers of one errors field with identical criteria, stays: they have the same kind, where the second is still unreachable, and its message says so. `CHECKED_EXCEPTION_UNHANDLED` stays true: a `DATABASE` handler covers a declared `SQLException`, and claims it.

## Tests

The tests follow named cases, one per route: each reproduced Graphitron 9 route asserts agreement, each divergence asserts the direction taken, and nothing claims general agreement with Graphitron 9. Where each belongs follows `docs/architecture/how-to/testing.adoc`, "Where the logic runs": the edge cases run the emitted methods alone, and requests show the wiring.

**The document.** `scenarios/error-handler-dispatch-order` under `graphitron-model/src/test/resources/facts/` states services whose payloads list unions of `@error` types that between them hold what the cases below need: all three kinds, a `VALIDATION` entry between two dispatch handlers of one type, a broad `GENERIC` handler declared ahead of a `DATABASE` one within a type and across two, a blank `description:`, two unions sharing a member, and an `@error` type no channel lists. It claims the handler rows it rests on. A scenario is generated and compiled into `graphitron`'s test sources, so the tests below call its `ErrorRouter`, `ErrorMappings` and `<ErrorType>Fetchers` as typed classes. It does not extend `undecided/error-handlers.graphqls`, since `undecided` only shrinks.

**The query** (pipeline tier, beside the emitter, through `FactGraphs`): what `ErrorMappingsQuery` answers for the document, as data: each type's handlers per kind in array order with their content, the blank `description:` read as none, the type no channel lists, and each union's members in order.

**The emitted methods**, each calling the scenario's `claim`, then `typeOf<Union>` and `messageOf` with the same context, so dispatch and both readers are asserted together:

- `DataAccessException` around an `SQLException` a `DATABASE` handler matches, behind a `GENERIC` handler on `RuntimeException` declared first: the `DATABASE` handler claims, for the two in different types and for the two in one type.
- A service's own exception around a `DataAccessException`: the `GENERIC` handler for it claims, ahead of a bare `DATABASE` handler declared first; with no such `GENERIC` handler it is unclaimed.
- A `DataAccessException` no `DATABASE` handler matches: the `GENERIC` handler claims it. The same for a `DataAccessException` subclass with no `SQLException` below it, the first consumer's domain exceptions.
- A chain with two `SQLException`s, a `DATABASE` handler matching only the deeper one declared first and one matching the first declared after: the later one claims. With only the first of those and a `GENERIC` handler the deeper one passes, the `GENERIC` handler claims, and both readers answer it.
- A bare `SQLException` (divergence (g)): the `DATABASE` handler claims it ahead of a `GENERIC` handler on `Exception` declared first, and a `GENERIC` handler on `SQLException` claims it where no `DATABASE` handler matches.
- Divergence (a): a `GENERIC` handler for an exception inside a wrapper no handler names claims it.
- Divergence (c): a `DATABASE` handler without `description:` answers the `SQLException`'s message, not jOOQ's; a `GENERIC` handler that matched a cause answers the cause's.
- Divergence (e): a throw inside a `CompletionException` around an `ExecutionException` is dispatched by what they hold, and a `GENERIC` handler on `RuntimeException` claims that and not a wrapper; a chain of nothing but wrappers is dispatched by the innermost.
- Divergence (f): a `DATABASE` handler whose `matches:` text stands only in a non-jOOQ link between the outer exception and the `SQLException` claims.
- One exception claimed at two fields of the request, for a container holding type A and for one holding B before A: each container's `typeOf` answers the member dispatch chose there.
- A source no handler claimed, and a null context: `typeOf` answers the `VALIDATION` member for a `GraphQLError` and `null` otherwise, and `messageOf` the source's own message.

`ErrorRouterDatabaseMatchesTest` keeps its cases on how `matches:` reads a chain; its assertions on `matchesSource` become assertions on which mapping is recorded, and its two cases about the re-check itself (`matchesSource_withANullContext_evaluatesTheSourceAlone`, `twoRootsForOneSource_answerTheSameInEitherOrder`) go with it. `ErrorMappingsClassGeneratorTest` asserts the text of the initializers and is deleted with its subject: the query test and the claims above hold each of its cases. `OutboxFailureSettleTest` asserts a refused early commit is a `DataAccessException` with the driver's exception as its cause.

**Requests** (execution tier):

- The goal's union on the sakila example, catch-all member first: an overflowing rental rate lands in `FilmRentalRateOverflow` with its `description:`. This is the feature's one happy path.
- A refused commit, on a new sakila mutation writing `mutation_scope_deferred_child`, whose foreign key is deferred: a `DATABASE` handler on `23503` claims it, and with only a `GENERIC` catch-all on `RuntimeException` that claims it. It is a request because the refusal is PostgreSQL's, at a commit the emitted scope makes.
- A batched producer below the root, whose throw reaches `claim` inside a `CompletionException`: `ChildOutcomeExecutionTest`'s scenario, asserting that a `GENERIC` handler on `RuntimeException` answers the author's exception's own message.
- An `@outbox(on: ERROR)` message reading `$error.__typename` and `$error.message` on a channel that mixes the kinds, broad `GENERIC` first: the message holds what the response shows. An existing exception to that agreement is left as it is and noted here so the test does not reach for it: a refused commit writes the failure messages before the fetcher claims anything, so their `$error` reads nothing while the response has a member. R1228 records it as open.
- Divergence (d) is pinned by `GraphQLQueryTest.createFilmWithErrors_aliased_pathNamesTheAlias`, and the `GENERIC` handlers on `IntegrityConstraintViolationException` by the sakila requests that use them today; neither is repeated.

## User documentation (first-client check)

`docs/manual/reference/directives/error.adoc`, Constraints, replacing the bullets "Declaration order decides", "Nothing sorts by specificity" and the cross-variant sentence of the duplicate-criteria bullet:

> * A database error is offered to the channel's `DATABASE` handlers first, and only then to its `GENERIC` handlers. A database error is jOOQ's `DataAccessException` or the driver's `SQLException`, or a subclass of either, as your code threw it. Any other exception is offered to the `GENERIC` handlers only, even when a database error is among its causes. A `GENERIC` catch-all on `RuntimeException` therefore does not take a database error from a `DATABASE` member, wherever either is declared.
> * A `DATABASE` handler reads the first `SQLException` in the database error's cause chain: `sqlState` and `code` come from that one, and `matches:` reads the messages from the exception your code threw down to it.
> * Among handlers of one kind, declaration order decides, and the first match wins: the channel's `@error` types in declaration order, then each type's `handlers:` in array order. Declare the narrow handler before the broad one; a broad one declared first leaves the narrow one unreachable.
> * Two handlers of the same kind with identical criteria are rejected: the second would be unreachable.
> * Matching starts at the exception your code threw. The `CompletionException` or `ExecutionException` a future wraps it in is never offered to a handler, so a catch-all on `RuntimeException` claims the exception inside, and `message:` reads that one.

The same page says in five other places what a `DATABASE` handler matches, and each changes with the rule:

- the `handlers` parameter row: "The first entry whose criteria match, in the order described under Constraints, wins";
- the `handler` row: "`DATABASE` matches a database error by the first `SQLException` in its cause chain, narrowed by `sqlState`/`code`/`matches`", in place of "any `java.sql.SQLException` in the cause chain";
- the `className` row, whose "matches any `SQLException`" becomes "matches database errors";
- the paragraph after the canonical example, "When the service method throws an exception carrying a `java.sql.SQLException`", which becomes "When the service method throws a database error whose `SQLException` has SQL state `23514` and a message containing `year_check`";
- the Constraints bullet "For `DATABASE`, supply at least one of", whose "every `SQLException` on the channel" becomes "every database error on the channel".

`docs/manual/how-to/error-channel.adoc`: the section "Handler dispatch: source order, cause-chain unwrap" is retitled and rewritten to the rule with the goal's example. The loop it prints starts at the outer exception and names the two arrays; "Source order wins" becomes order within a kind; its sentence that a `RuntimeException` wrapping a `DataAccessException` will match a `DATABASE` handler says the opposite, with the `GENERIC` handler such a service declares; and its "orthogonal fields" sentence goes. The `message:` steps say the text is the claiming handler's. Of the pitfalls, "Source order is significant" becomes "Order matters within a kind", and "Cause-chain unwrap is per mapping, not per source-order step" says the same within a kind.

`docs/manual/how-to/migrating-from-legacy.adoc`, the `@error` bullet of "Things that didn't change", gains: "Dispatch keeps Graphitron 9's order: a database error goes to `DATABASE` handlers, then to `GENERIC` ones, which Graphitron 9 did not offer it to; anything else goes to `GENERIC` handlers only; each kind in declaration order." Its sentence on subclassing `SchemaBasedErrorStrategy` keeps the catch-all advice until R1171 replaces it, and gains: "Name the catch-all's class narrowly and give it a `description:`: a `GENERIC` handler on `DataAccessException` without one answers jOOQ's message, which carries the SQL statement." It also gains, for the zero-row refusal: "A handler on Graphitron 9.4's `no.sikt.graphql.exception.NoRowsAffectedException` becomes `{handler: GENERIC, className: "java.lang.IllegalStateException", matches: "matched zero rows"}`, which claims the `ZeroRowsMatchedException` a list-input `UPDATE` throws when a key matches no row." It links the history page below for the divergences.

A new history page, `docs/history/error-dispatch-divergence.adoc`, sibling of `argument-resolution-divergence.adoc` and listed in `docs/history/index.adoc`: the compatibility ruling with its date, Graphitron 9's dispatch as described above (version 9.4.4), and divergences (a) to (h) with their reasons, saying of each who decided it.

## Roadmap entries

- Changelog: routing changes for a Graphitron 10 schema that mixes kinds with a broad handler of the other kind declared first, or that relies on a `DATABASE` handler claiming a non-jOOQ exception wrapping a database error. The commit is `feat(R1167)!` with a `BREAKING-CHANGE:` footer: "A database error (a `DataAccessException` or an `SQLException`) now reaches `DATABASE` handlers before `GENERIC` ones, and any other exception reaches `GENERIC` handlers only; a schema that relied on a `GENERIC` handler declared first taking database errors declares a `DATABASE` handler for them instead, and one that relied on a `DATABASE` handler claiming its own exception around a database error declares a `GENERIC` handler for that exception. A `DATABASE` handler reads only the first `SQLException` of the chain. On a batched field a handler now claims the exception inside the `CompletionException`, never the wrapper, so `message:` and the type's extra fields read the exception the service threw. A commit the database refuses reaches handlers as a `DataAccessException`, so a `GENERIC` handler on `RuntimeException` now claims it."
- R1228 (`emitters-read-the-store`): "The `@error` handlers are stated" stays open and says what is left of it, the walk's refusals about a handler as stored defects and the deletion of `ErrorType.Handler`. Its INSERT node's open point about a refused commit's failure messages stands as written.
- R1168 (`shadowed-error-handler-is-reported`), where it still describes the store read this plan does not make: its stored sequence replaces the order in `ErrorMappingsQuery`, not in `ErrorChannelRelation`; its sentences on a dispatch index go, since nothing is indexed; and a database error is one whose outer exception is a `DataAccessException` or an `SQLException`.

## Retired vocabulary

- "source order", "source-declaration order" and "Declaration order decides" as the description of dispatch across kinds: emitted javadoc on `ErrorRouter.claim`, `Mapping` and the mappings class; the javadoc of `ErrorDispatchFragments.outcomeArm`; the class comment of `ErrorRouterClassGeneratorTest`; `error.adoc`; `error-channel.adoc`, whose sections "Handler dispatch: source order, cause-chain unwrap", "Source order wins", "Source order is significant" and "per source-order step" carry it.
- "inspect orthogonal fields" and "reach different exceptions" (the claim that `GENERIC` and `DATABASE` handlers cannot overlap): `error.adoc`, `error-channel.adoc`.
- The `claim` loop printed in `error-channel.adoc` with `thrown` as the start of the walk.
- `ErrorMappingsClassGenerator` and the `concat` helper it emits; `ErrorChannelRelation.membersByOutcome`.
- `matchesSource`, "chain root", `addRoot` and `rootsOf`, and "re-check" for what the readers do: `ErrorRouterClassGenerator`, `ErrorTypeFetcherClassGenerator` with `lastOverrideIndex`, the javadoc of `TypeUnitCommand.ErrorFetchersUnit`.
- "unwrapped" and "thrown bare" for a refused early commit: the javadoc of `MutationFieldScopeEmitter.commitWrite`.
- `ErrorDispatchFragments.outcomeCatchArm`.

## Other solutions we've considered

- **Narrowest first (the discarded R1165).** Ends the ordering chore, but answers differently from Graphitron 9 wherever a broad handler of one kind was declared first, which the ruling excludes.
- **`DATABASE` always before `GENERIC`, whatever the throw.** One emitted order, no runtime selector. It sends the second route under "Today" (a service's own exception around a database error) to the `DATABASE` member, as today, against Graphitron 9.
- **Graphitron 9's single kind, no `GENERIC` part for a database error.** Exact Graphitron 9 for routing between handlers, but it breaks Graphitron 10's own schemas, whose `GENERIC` handlers on `IntegrityConstraintViolationException` claim database errors, and Graphitron 9 did not leave those throws unclaimed: it handed them to consumer code. R1171's default member is the Graphitron 9 answer for them, and placed between the two parts it reproduces Graphitron 9 wherever it is declared.
- **Two phases for every throw (this item's plan before 2026-11-11).** A database exception `DATABASE`-first then `GENERIC`, any other `GENERIC`-first then `DATABASE`. The second phase for a non-database exception reproduces nothing Graphitron 9 did, keeps the second route under "Today" open whenever no `GENERIC` handler matches, and is reachable otherwise only through a `GENERIC` handler that covers the class and fails its `matches:`. It also needs two independent orders where the rule here needs one and a suffix of it.
- **Graphitron 9's registered-class gate in this item.** Reproduces Graphitron 9's top-level answers for wrapped exceptions (divergence a). It changes only throws Graphitron 9 left at the top level, which Alf ruled on 2026-11-11 the compatibility ruling does not cover (divergence a).
- **The default member inside this item.** It is a new authored fact with its own grain question (Graphitron 9's was application-wide), its own validation and its own reference pages, so it is R1171; this item fixes the order it slots into, and its `outerKind` enum leaves room for the `ILLEGAL_ARGUMENT` kind R1171 adds.
- **Filter by kind at runtime.** `Mapping` gains a kind accessor and `claim` makes two passes over the mixed table. The split is known when the generator runs, so it is emitted once.
- **A stored match-order relation.** The order is an `ORDER BY` over handler kind and position already in the store; a relation for it holds nothing a query does not, while `ErrorMappingsQuery` is its only reader. R1168 judges handlers by the same order, within a kind and as a store rule, so it is the second reader and stores the order when it lands; whether a throw is a database error stays out of the store either way, being a fact about a throw.
- **Work the claim out again on the read side.** What the code does today and this plan did until 2026-12-23: `claim` records the exception a source was wrapped in, and `typeOf<Container>` and `messageOf` try the handlers again against it. Under the rule here that needs a second test beside the first, whether dispatch offered this source to the `DATABASE` handlers, since a `GENERIC` handler can claim an `SQLException` deeper than the first and a source with no recorded wrapper may or may not have been a database error. Recording the handler that claimed removes the question, the walk and the cut-offs that kept it short. Recording only the throw's kind was turned down earlier because it copies what the recorded wrapper determines; the wrapper is no longer recorded, so nothing is held twice.
- **Record the claim by source alone.** One exception claimed at two fields whose containers share a member would answer the shared member at both, where dispatch chose another at one of them. The container is in the key for that reason.
- **Leave the mappings class on `ErrorType.handlers()`.** It is ordered and tagged by kind already, and nothing new would be read from the store. It extends an emitter that reads the walk's classification, which the codebase replaces instead. Taking only the order from the store and the content from the model, this plan until 2026-12-23, needed an index between the two and a check that they agree.
- **Keep a database error to `DataAccessException`.** Exactly Graphitron 9's test. A `DATABASE` handler would stop claiming what a `@service` method declaring `throws SQLException` throws, so `CHECKED_EXCEPTION_UNHANDLED` would have to stop accepting one there, which refuses schemas that build today to reproduce an answer no Graphitron 9 schema is known to have got.
- **Take a bare `SQLException` as a database error, and leave the refused commit bare.** `DATABASE` handlers claim it, and a `GENERIC` catch-all on `RuntimeException` still misses it, although the same refusal on a transaction the consumer owns, and on Graphitron 9, is a `DataAccessException`.
- **Unwrap for the outer kind only, and keep walking from the caught exception.** Smaller, and nothing changes for a batched field. It leaves two definitions of where a throw starts, and the catch-all on a batched field keeps claiming the `CompletionException`.

## First-client evidence

The first Graphitron 9 consumer studied is sis, an internal application on Graphitron 9.4.4, read on 2026-11-11 from its repository and from the Graphitron 9.4.4 sources it builds against. What it declares and does, as it bears on dispatch:

- 68 `@error` types with 188 handlers: 186 `DATABASE`, all keyed on Oracle `code:` (none on `sqlState:`), and 2 `GENERIC`. 161 producer fields have an errors union (94 `@mutation`, 67 `@service`).
- One type, `UgyldigInput`, carries 84 `DATABASE` handlers and is the first member of 159 of the 161 unions.
- The two `GENERIC` handlers are always declared after `UgyldigInput`, with no `DATABASE` member after them. Neither divergent route under "Today" occurs; this item changes no answer its declared handlers give.
- It subclasses `SchemaBasedErrorStrategy`: an unclaimed `DataAccessException` (`createDefaultDataAccessError`, with a sanitised message and a trace reference), every `IllegalArgumentException` (61 of its services throw one to reject input; response path, the exception's own message) and validation violations all become `UgyldigInput` in the payload. That is divergence (b), and the reason R1171 exists.
- All ten of its domain exception classes extend `DataAccessException` and are thrown without an `SQLException` cause. On Graphitron 9 each went to the `DATABASE` list, matched nothing, and reached the default; its `GENERIC` handler on one of them (`UgyldigId`, on `UgyldigVerdiException`) could never claim. Here it claims (the `GENERIC` part of a database exception's order), until R1171's default precedes it.
- It already depends on declared order within a kind, and carries handlers an earlier one of the same kind shadows (in `LeggTilVeivalgperioderForKullError`, `UgyldigInput`'s `I01_EMNEKOMBINASJON` ahead of `VeivalgperiodeFinnesAllerede`'s `I01_EMNEKOMBINASJON_VALG`; in `OpprettStudieoppbygningsdelerError`, a `code`-only handler ahead of two narrower ones). `UgyldigInput` holds two exact duplicate pairs, and two unions repeat a `UgyldigInput` tuple in another member; `ERRORS_FIELD_HANDLERS_REPEATED` rejects every channel that contains them, which Graphitron 9 accepted. Input for R1168.
- Its `FantIngenOppforingAaEndre` maps Graphitron 9.4's `NoRowsAffectedException` in 12 unions. The port replaced it with `GENERIC IllegalStateException`, `matches: "matched zero rows"` (below); this item's migration-guide text names that replacement.

The above is sis's main branch. sis also has a Graphitron 10 port in progress (branch `sis/upgrade-graphitron`, tracked in its `sis/GRAPHITRON10_STATUS.md`), which rebuilt Graphitron 9's consumer code as handlers before this item existed. Read on 2026-11-12, as it bears on this item:

- `UgyldigInput` is declared last in every union (79 reordered), so the specific members win under today's single order.
- `UgyldigInput` carries a `GENERIC` handler on `IllegalArgumentException` without `description:`, and a `GENERIC` catch-all on `DataAccessException`, last in its list, whose message a `FetcherErrorResponse` recomputes as Graphitron 9's text plus the trace reference (on R1087's hooks).
- The duplicate criteria came off `UgyldigInput` because the duplicate-criteria rule (now `ERRORS_FIELD_HANDLERS_REPEATED`) forced it.
- `ErrorMapper` throws a new `SjekkskrankeException` for ORA-02290 instead of `UgyldigVerdiException`, so `UgyldigId`'s `GENERIC` handler does not take it ahead of the catch-all, which gives Graphitron 9's answer.
- `FantIngenOppforingAaEndre` matches `GENERIC IllegalStateException` with `matches: "matched zero rows"`, the shape `ZeroRowsMatchedException` keeps matching, plus a `GENERIC` handler on its own `FinnesIkkeException`.

Under the rule here the port answers as it does today: its `DATABASE` handlers already precede its `GENERIC` ones for every database error, since `UgyldigInput`, the only member carrying both, is last, and none of its exceptions wraps a database error in a non-jOOQ class. Where Graphitron owns the transaction it gains one: a refused commit no `DATABASE` handler matches lands in its catch-all on `DataAccessException`, as on Graphitron 9. What the port shows is what this item and R1171 spare the next Graphitron 9 consumer: the union reordering, and the exception reclassification that keeps a `GENERIC` handler on a `DataAccessException` subclass from claiming ahead of the default.

## Architect consultation

`principles-architect` was consulted six times: at take-up, again when the plan's claims had been checked against the tree and the Graphitron 9.3.0 source, on the revision against the first consumer, on the answer to review round 1, and twice on 2026-12-23, when the plan was taken up against a tree a month older than the one it was written for. The first two accepted the runtime phase (a fact about the throw, not the schema) and the two-kind rule. What the plan holds from them:

- Emit both orders at generation time and choose at runtime through one selector, instead of a kind accessor and runtime filtering.
- Read the order from the store, not from `ErrorType.handlers()`, keyed by the `@error` type the handlers are written on.
- One definition of the outer exception, used by the selector and the walk alike, in this item and not a separate one; the batched-field change goes in the `BREAKING-CHANGE:` footer.
- No stored relation for the order while it has one reader; say which reader R1168 is expected to be.
- Test with named fixtures per route and per divergence.

The third, on the revision against the first consumer, judged the asymmetric rule sound if stated as one order rather than two phases (`DATABASE` scoped to jOOQ's errors, as the rule then had it, and `GENERIC` the universal tail), with the default member a conditional middle step. The plan takes from it: the one-order statement and the per-kind sequences, an enum classifier instead of a boolean, the first-`SQLException` read, the default member as its own item with this item's goal narrowed to say so, and leaving Graphitron 9's registered-class gate out, since a `GENERIC`-only gate would be half of Graphitron 9's rule and the reading of the ruling here does not require it.

The fourth, on 2026-11-12, shaped how the readers re-derived the claim and how handler order in the store was held against content on the model. Both are gone from the plan. What stands from it: no test asserts emitted text, and the new read is pinned by a `scenarios/` document and a test reading it, not by an addition to `undecided/error-handlers.graphqls`.

The fifth was asked about the bare `SQLException`: the signed-off rule sent it to `GENERIC` handlers only, while a refused commit had come to reach the fetcher as one and the build had come to accept a `DATABASE` handler for a method declaring it. It recommended counting it as a database error and also wrapping the refused commit, having found that a catch-all on `RuntimeException` misses it; asked for (g) and (h) to be listed; and proposed that one emitted walk serve every reader, which leaves the mappings class the only reader of handler order and lets its own query read content too. The plan takes all of that but the shared walk.

The sixth was asked about going further than the shared walk: replacing the mappings emitter over the store, and recording the handler that claimed instead of trying the handlers again. It agreed with both, and found the flaw in the second as proposed, which keyed the record by the source alone; the container is in the key for its counter-example. It also asked for the emitter to throw on a row that breaks one of `TypeBuilder`'s rules, for the member order of an interface to stay by name, for the correction to the `Claims` javadoc on completion order, and for the walk's refusals about handlers, `ErrorType.Handler` and `ErrorTypeFetcherClassGenerator`'s move to stay out of this item. The plan takes all of it. It noted that `ERRORS_FIELD_HANDLERS_REPEATED` compares handler text as written, so a blank `matches:` and an absent one are not repeats there though they dispatch alike; that is left to R1168, which replaces the rule.

The first two consultations also pointed out that the ruling's reach over `message:`, `path:` and unclaimed throws is not written down; divergences (a), (c) and (d) were ruled by Alf on 2026-11-11, and (b) is deferred to R1171. On where the ruling lives, they found no `docs/architecture/` page owning dispatch semantics and suggested the history page this item creates, with an optional line in `runtime-extension-points.adoc` if the ruling should bind beyond dispatch; that placement is for Alf and Filip.

## Reviewer findings

### Round 1: Spec → Ready (session_01FY5UvsLHL4QaoqPYs6hAmA, 2026-11-11)

Verdict: withhold. The goal reads cleanly on its own and is reachable: the account of Graphitron 9
holds against the v9.3.0 source, the account of today holds against the tree, and every class,
method, relation, test and doc passage the body names exists as named. Question two passes: the
plan extends `ErrorChannelRelation`, `ErrorMappings` and `ErrorRouter` and stands nothing beside
them. One finding on question one holds the gate.

**Finding 1 (question one: goal communication and viability). The goal promises "the same
`message:`", and the item leaves open whether that holds.** Divergences (c) and (d) are marked
"Needs a ruling", the goal section says both rulings are needed before the item is Ready, and
neither is recorded here or under `docs/`. Until they are, a reader cannot say what a consumer
sees in `message:` from a handler without `description:`, or in `path:` on an aliased field, and
those are two of the four things the goal is about.

The plan also covers only the recommended arm of each. "Tests" carries "(or the reverse, per the
ruling)" twice, and "Implementation" has nothing for the reverse: (c) reversed has
`ErrorTypeFetcherClassGenerator.messageMethod` read the recorded root's message where it reads
the source's today, and (d) reversed changes `pathMethod` and the standing
`GraphQLQueryTest.createFilmWithErrors_aliased_pathNamesTheAlias`. An implementer handed the item
as it stands meets a fork that is not theirs to settle.

Satisfied by: each ruling recorded under "Divergences kept" with who gave it and when, the two
markers and the conditional halves of the two tests removed, and, where a ruling goes against the
recommendation, the implementation and user-documentation text for that arm added. In the same
pass, say whether (a) and (b) were confirmed: "Architect consultation" calls them "proposed as
kept", and (b) is the widest of the four, since on Graphitron 9 every `IllegalArgumentException`
and every unclaimed outer `DataAccessException` went to consumer code.

_Response (2026-11-11, session_01WkW2JJGJqUgYuR5HA3Dm35, which revised the body in two commits;
noted here on 2026-11-12 by session_01FY5UvsLHL4QaoqPYs6hAmA)._ Alf ruled (a), (c) and (d) on
2026-11-11, each kept, and "Divergences" records each ruling with its reason; the goal section
names all three. The two "Needs a ruling" markers and the conditional halves of the two tests are
gone: the (c) and (d) tests under "Tests" name the direction ruled, and (d) names
`createFilmWithErrors_aliased_pathNamesTheAlias` as its fixture. No ruling went against a
recommendation, so no implementation arm was added. (b) is not kept: it is deferred to R1171
(`error-channel-default-member`), and the goal's second paragraph says what stays different until
that lands. The same revision changed the rule itself, against the first consumer's schemas:
dispatch is one order, the `DATABASE` handlers only for an outer `DataAccessException` and then
the `GENERIC` ones, so the round's reading of the body does not carry over and the next pass
reads "The rule" and "Implementation" afresh.

**Not holding the gate.** Three observations for the author to weigh.

* *Two corners of the compatibility claim are not in the divergence list (question one).* "The
  rule" says every throw Graphitron 9 put into a payload through a handler is claimed by the
  handler Graphitron 9 chose. Graphitron 9's `unwrapCompletionException` removes one
  `CompletionException` and never an `ExecutionException`, where `outer` removes any depth of
  both; a throw whose outer exception on Graphitron 9 was an `ExecutionException`, or a second
  `CompletionException`, around a `DataAccessException` went to the `GENERIC` list only and goes
  `DATABASE`-first here. And `DataAccessMatcher` read the first `SQLException` only, so a
  `DATABASE` handler declared earlier that matches a deeper `SQLException` claims here ahead of
  the handler Graphitron 9 chose; (a) says a handler that matched still matches, which is true
  and is not the same as it still winning. Both are narrow, and the history page is where they
  would be stated.

  _Response (2026-11-11 revision, sharpened 2026-11-12)._ The wrapper depth is divergence (e).
  The deeper `SQLException` is no longer a divergence: a `DATABASE` handler is offered the first
  `SQLException` only, as on Graphitron 9, with an execution test for the two-`SQLException`
  chain. The wider `matches:` read that remains is divergence (f). The sentence in "The rule"
  that every throw is claimed by the handler Graphitron 9 chose now excepts (e) and (f) by name.
* *What a run without a store reads (question two).* `EmitPlan.produce` hands the emitters
  `ErrorChannelRelation.empty()` when there is no store. The member check in
  `ErrorMappingsClassGenerator.generate` passes on it vacuously; the planned kind-sequence check
  walks the model's `@error` types, so on an empty relation every type with a dispatch handler
  differs. Both mojos construct the generator with a store, so this reaches test harnesses only
  (`TypeFetcherRenderTestSupport`, `SchemaShapeRenderTestSupport`), but the plan does not say
  what `empty()` means for the third component.

  _Response (2026-11-12, session_01FY5UvsLHL4QaoqPYs6hAmA)._ "A run without a store" under
  "Implementation" is rewritten. The 2026-11-11 revision answered this by narrowing the check to
  the types the relation holds, which let a store missing a type pass in a real run, and left
  the harness question for pickup. Now the check is total over the model's types whenever the
  relation was read from a store, and the no-store relation is told apart from a store with no
  rows. The harness question is answered from the tree: `GraphitronSchemaClassGeneratorTest`
  renders `@error` types with dispatch handlers and no store, asserting emitted text, and those
  cases are deleted, not carried onto a relation. "Tests" replaces "assert both emitted
  sequences" with a fact document and a reader test for the read, and execution fixtures for
  the dispatch index and the `lastOverrideIndex` cut-offs.
* *The read-side selector's fallback (question two).* As worded it answers
  `dataAccessFirst(source)` when roots are recorded and none is a `DataAccessException`. A
  `DataAccessException` claimed by a `GENERIC` handler through a wrapper of another class then
  reads `DATABASE`-first where dispatch went `GENERIC`-first. The answer is still the one
  dispatch gave, because a `DatabaseMapping` claims only an `SQLException` and a
  `DataAccessException` is not one; the selector's javadoc or its unit test is where to say so,
  or the fallback is taken only when no root is recorded.

  _Response (2026-11-12, session_01FY5UvsLHL4QaoqPYs6hAmA)._ The 2026-11-11 revision took the
  fallback only when no root is recorded. Under the new rule that was still not enough: a
  `GENERIC` handler can claim an `SQLException` deeper than the first, and the readers would
  re-check the `DATABASE` mappings against it because its root is a `DataAccessException`. The
  read-side classifier is replaced by `offeredToDatabase`, true only for the first
  `SQLException` below a recorded `DataAccessException` root, over one `firstSqlException`
  helper `claim` calls too. An execution fixture and the unit cases under "Tests" pin it, and
  the two shapes turned down are under "Other solutions".

_Note (2026-12-23, session_01FY5UvsM5wrS7FwVMvE9GUy)._ The body was revised after its sign-off of
2026-11-12, and three responses above describe parts it no longer has: `offeredToDatabase` and
its unit cases, the kind-sequence check with its no-store relation, and the deletion of
`GraphitronSchemaClassGeneratorTest`'s cases, a class trunk has since deleted. The readers now
answer from the handler `claim` recorded, and the mappings class reads handlers from the store
alone, so none of the three questions arises. "The rule" gained the bare `SQLException`, and
"Divergences" (g) and (h). The next pass reads the body afresh.

### Round 2: In Review → Ready (session_01FY5Uvs53HviBARrn62gf4J, 2026-12-23)

Verdict: rework. The dispatch code is the change the spec approved and reads correctly against
"The rule". `ErrorRouter.claim` strips wrappers through `failureOf`, classifies through `outerKind`,
offers `firstSqlException` alone to `Handlers.database` and walks `Handlers.generic` over the chain.
`claimedIn`/`claimedAs` replace the re-check. `ErrorMappingsEmitter` over `ErrorMappingsQuery`
replaces `ErrorMappingsClassGenerator`. `commitWrite` wraps a refused commit as
`DataAccessException("Could not commit transaction", …)`. The docs and the history page are in place,
and the retirement sweep is clean. `ErrorDispatchOrderTest` holds every case the spec lists under
"The emitted methods". The gate fails on question 2, plus the reconciliation precondition.

**Finding 1 (question 2: completeness evidence). Two of the four requests the spec names under
"Tests → Requests" were not delivered, and nothing in the body says why.**

- *A refused commit, on a new sakila mutation writing `mutation_scope_deferred_child`*: a `DATABASE`
  handler on `23503` claims it, and a `GENERIC` catch-all on `RuntimeException` claims it where
  that is the only handler. No such mutation exists in `graphitron-sakila-example`. The refused-commit
  tests in `MutationScopeExecutionTest` run on fields that have no errors channel. The only evidence
  for the wrap is `OutboxFailureSettleTest`, which asserts the exception's shape and claims it through
  a hand-built `DATABASE`-only table. The behaviour the `BREAKING-CHANGE:` footer promises ("a
  `GENERIC` handler on `RuntimeException` now claims it") is not demonstrated anywhere. The spec gives
  the reason this case belongs in the execution tier: the refusal is PostgreSQL's, at a commit the
  emitted scope makes.
- *An `@outbox(on: ERROR)` message reading `$error.__typename` and `$error.message` on a channel that
  mixes the kinds, broad `GENERIC` first*, showing that the message holds what the response shows.
  Every `$error` message in the tree sits on a `DATABASE`-only or `VALIDATION` union
  (`FilmInsertError`, `outbox-error-outcome.graphqls`). The companion's reading of the new claim
  record is therefore never tested on the ordering this item changes.

Satisfied by: both requests added as specified. Alternatively, if one is judged unnecessary, the
spec says so and names the test that carries its evidence, and a reviewer accepts that substitution.

**Finding 2 (approval precondition: the body reflects what shipped).** The In Progress → In Review
commit changed only `status:`. The body is still the full plan, with no "shipped at `1d1d604`" notes
and no account of the two requests above. Collapse the plan sections into shipped notes and name
whatever work remains.

**Not holding the gate.**

- The spec says `commitWrite` "drops `throws SQLException`". The emitted method still declares it
  (`MutationFieldScopeEmitter.commitWrite`, `.addException(SQL_EXCEPTION)`), although no path throws
  one any more. `OwnedTransactionBodyExecutionTest.body` still says "The early commit throws the
  refused commit as the SQLException it is", which is the "thrown bare" vocabulary this item retires.
  Either drop the declaration as specified or record why it stays, and reword the comment.
- "Architect consultation" lists six consultations, and none of them is the one owed before handing
  over for review. Name the consultation at the next handover, as CLAUDE.md asks.
- `mvn install -Plocal-db` passes on trunk `d1ff8ee`. The first run failed in `graphitron` with
  `paged_group` unresolved, because the fast-forward had brought new DDL. The failure went away after
  the database was re-seeded (`.claude/web-environment.md`), so it was not this item's.
