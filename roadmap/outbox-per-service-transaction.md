---
id: R1224
title: "@outbox on a transactionControl: SERVICE field writes its success messages in every transaction the service commits"
status: Backlog
bucket: feature
priority: 5
theme: runtime-connection
depends-on: []
created: 2026-12-01
last-updated: 2026-12-01
---

# @outbox on a transactionControl: SERVICE field writes its success messages in every transaction the service commits

## Goal

A mutation field with `@service(transactionControl: SERVICE)` and `@outbox` gets its success messages written inside the transactions its service commits, so each message sits in the same database transaction as the rows it explains, as it already does on every other `@outbox` field. Today such a field's success messages are written after the field settles, in a transaction of their own (`outbox.adoc` § When), which breaks the outbox's core promise (the message exists if and only if the write committed) and leaves a consumer that links row changes to their actor by transaction id with no actor at all: GitHub issue sikt-no/graphitron#590, where fs-plattform's event log reads the actor from a `pg_logical_emit_message` with the same transaction id as the WAL row changes. When this lands, graphitron writes the field's success messages as the last statements of every outermost transaction the service opens and commits on the `DSLContext` graphitron hands it, and only in a transaction that wrote something; a rolled-back transaction takes its messages with it. The consumer's hand-written jOOQ `TransactionListener` (`GrunnlagSporing` in opptak) and the services' own context-message code go away, and `@outbox` supplies `$scope.operationName`, which a service cannot know.

## Design notes for Spec

Gathered at filing from the issue, the code and a `principles-architect` consultation; Spec settles them.

* **The seam is the emitted transaction provider, not a jOOQ listener.** `GraphitronTransactionProvider` (emitted by `GraphitronTransactionProviderGenerator`) already demarcates every transaction on the pinned connection, the service's included: a scope stack of `TopLevel`, `Savepointed` (dev mode) and `Joined`. The messages are a pre-commit step on closing the outermost scope with commit, installed by the connection carrier while a service-controlled field with success messages runs. Nested (`Joined`) scopes write nothing. In dev mode (`CommitPolicy.ROLLBACK_ONLY`) the carrier turns autocommit off without opening a scope for a service-controlled field, so the service's own outermost transaction is the `Savepointed` scope at the bottom of the stack and "outermost of the service's own" falls out of the stack as it is.
* **Recommended: this replaces the after-settle success path rather than sitting beside it.** Timing follows from `transactionControl`, which the author already states, rather than from a new directive argument (`perTransaction: true`) or a new `OutboxOutcome` value (`on: COMMIT`); either would splice timing into another axis and add a second mode. What it deletes: `ServiceEmission.afterSettle`, the service-controlled branch of `ServiceEmission.written`, the carrier's success slot and `onFieldSuccess` in `MutationFieldScopeEmitter`, and the at-most-once success prose in `outbox.adoc` and `runtime-extension-points.adoc`. It is a break for a schema whose service-controlled success message reads `$result`; whether the after-settle path has reached a released version decides how much of a break, for Alf and Filip to confirm.
* **`$result` is refused on such a message.** It is written before the service returns, so its value does not exist yet. The refusal is the existing `ARGMAPPING_SOURCE_MISFIT` ("the source must still exist when the message is written"), raised from the `outbox` stage, not a new code.
* **Store shape.** Today `ServiceEmission.serviceControlled` reads `graphitron_ast_service_entry.transaction_control` and resolves the default itself, and `graphitron_write_entry_defect_rule` evaluates the same predicate in SQL; the `$result` refusal would be a third reader. State transaction ownership once on the producer occurrence (a column on `graphitron_occurrence_producer_service` beside `validates`), and the message's timing (in the field's transaction, per service commit, after rollback) as a column on `graphitron_outbox_message`, which the emitter and the refusal read.
* **"Only a transaction that wrote" is a guard in the emitted SQL.** PostgreSQL: `pg_current_xact_id_if_assigned() is not null`; Oracle: `DBMS_TRANSACTION.LOCAL_TRANSACTION_ID` is not null. The database knows, triggers and writing routines included; a provider counting statements would guess. In dev mode the operation transaction may already hold an id from an earlier field, so the guard can let a message through there; dev mode discards everything, so this is to be stated, not fixed. Where the dialect choice is not already a stored fact, it becomes one.
* **ERROR messages are unchanged**: written after the field, in a transaction of their own. A service that commits and then throws now leaves both kinds, so the doc sentences "a call that commits writes its success messages and no failure message" and "a message never says more than the field's outcome" are rewritten for service-controlled fields.

## Open questions

* **Writes in autocommit.** A statement the service runs outside `transactionResult(...)` is its own transaction and carries no message. Refuse at runtime, warn once per calling method (the `warnConsumerJoin` precedent), or leave it? A refusal fails requests for something `runtime-extension-points.adoc` documents as allowed. Either way `outbox.adoc` states it.
* **ERROR after a commit.** Is an `ERROR` message still written when the service committed (and messaged) some transactions before failing? The issue says yes; no page states it.
* **Other connections.** A write on a connection the service gets elsewhere gets no message; documented, not detected.
* **Relation to R1129.** The transaction-start hook (R1129) attaches to the same scope stack. Shape one provider seam with a begin phase and a pre-commit phase rather than two mechanisms.

## Tests owed (for Spec to refine)

* Unit: the emitted provider's pre-commit step, compiled and called.
* Execution, PostgreSQL: a read-only transaction leaves no message; a rolled-back transaction leaves none; two commits leave two; a nested scope adds none; dev mode discards them with the rest; `$result` on such a message is refused at build.
* Fact documents: the timing column under `scenarios`, the refusal under `defects`.
