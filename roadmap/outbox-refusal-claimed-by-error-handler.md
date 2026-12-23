---
id: R1296
title: "An @error handler can claim a message the outbox function refuses"
status: Backlog
bucket: feature
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-23
last-updated: 2026-12-23
---

# An @error handler can claim a message the outbox function refuses

## Goal

When the database function that receives `@outbox` messages refuses one because of what the client sent, a schema author can have the client told so with a typed error, instead of the redacted "An error occurred. Reference: ..." every outbox failure gives today. `@outbox` makes a mutation field send a message to other systems through the database, in the same transaction as the field's write, and an `@error` type is a typed error in the field's payload, chosen by a handler such as `{handler: DATABASE, sqlState: "..."}`. It is an opt-in: an outbox failure the author has not opted in still fails the field redacted, and the write is rolled back in both cases.

The case it comes from: a mutation takes a list of ids and carries them in its message, so the client decides how large the message is, and the function refuses a message too large for its consumer with an SQLSTATE of its own. The author declares a type for that state and it never matches (type and field names are illustrative):

```graphql
type Mutation {
  assignFilms(in: AssignFilmsInput!): AssignFilmsPayload
    @mutation(typeName: UPDATE)
    @outbox(event: "FilmsAssigned", argMapping: "films: in.ids")
}

type TooManyFilms @error(handlers: [{handler: DATABASE, sqlState: "OB001"}]) {
  path: [String!]!
  message: String!
}
```

A client that sends several thousand ids should read `TooManyFilms` and split the call. Today it reads `null` and an opaque server error, and cannot tell that a smaller call would work.

Reported as [issue 605](https://github.com/sikt-no/graphitron/issues/605) against 10.0.0-RC66. The reporter's workaround is to limit the list in the schema or the service.

## What happens today

Read off the code on 2026-12-23, not reproduced; a Spec starts with a test that shows it.

* `OutboxEmitter.wrapped` wraps whatever a message's statement throws in `ErrorRouter.OutboxEmitException`.
* `ErrorRouter.claim` (`ErrorRouterClassGenerator`) returns `null` for any throw with that exception in its cause chain (`isOutboxFailure`), before it looks at a handler.
* The refusal is deliberate and documented: `docs/manual/reference/directives/outbox.adoc` § When says no `@error` channel can claim a failed emit, "since an outbox fault is not business data". This item is an exception to that rule, so the page and the javadoc on `claim` and `OutboxEmitException` change with it.
* `OutboxFailureExecutionTest.anUnclaimedFailure_writesTheFailureMessage_withoutItsErrorKeys` pins the redacted default, which stays.

## Questions for the Spec

* **How the author opts in.** The issue suggests two ways.
  * *Any `DATABASE` handler whose `sqlState` matches claims the failure.* Nothing new to write, but it is not an opt-in for schemas that exist: a handler on `23503` meaning "the language does not exist" would also claim a foreign key the outbox table itself violates, and tell the client something untrue. Limiting it to handlers that name an `sqlState` keeps a bare `{handler: DATABASE}` out, but not that case.
  * *The plugin's `<outbox>` block lists the SQLSTATEs that are the client's doing.* A failure with a listed state is offered to the field's handlers as any database error is; every other one is redacted as today. The states a function raises on purpose are a property of the function, and the function is named in the same block. Existing schemas do not change.

  The second looks better for that reason. A marker on the handler itself is a third way, which keeps the choice in the schema at the cost of a new argument on `@error`.
* **A listed state no handler claims.** Redacted at run time either way; whether the build should say something about it.
* **A service that commits its own transactions** (`transactionControl: SERVICE`). Its success messages are written after the service returned, so a claimed refusal there would give the client a typed error for a call whose writes stand. Whether that is acceptable and documented, or such a field keeps the redacted error.
* **Which messages.** Begin messages fail through the same wrapper as success messages. In a service that owns its transactions, a begin message's failure is thrown at the service's own `transaction(...)` call, so service code can see it first. `ERROR` messages are out of scope: they are written after the field has failed, and a failure in writing one is logged.
* **The field's own `ERROR` message.** Once the refusal is claimed, `@outbox(on: ERROR)` reads it through `$error`, so the event carries the typed error where its `$error` keys are absent today. That message goes to the same function, and if it carries the same list it is refused for the same reason and only logged; worth a sentence in the manual.
