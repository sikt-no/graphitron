---
id: R1298
title: "The failure message of a refused commit names the error the client was shown"
status: Backlog
bucket: bug
priority: 6
theme: error-channel
depends-on: []
created: 2026-12-23
last-updated: 2026-12-23
---

# The failure message of a refused commit names the error the client was shown

## Goal

An `@outbox(on: ERROR)` message that reads `$error` names the error the client was shown when what failed the field is a `COMMIT` the database refused (a deferred constraint, a serialization failure), as it does for every other failure an `@error` handler claims. Today its `$error` keys are absent, while the response carries the member the handler claimed.

```graphql
insertFilmReportingFailure(in: FilmCreateInput!): FilmInsertPayload @mutation(typeName: INSERT, table: "film")
    @outbox(on: ERROR, argMapping: "kind: $error.__typename, detail: $error.message, title: in.title")
```

A foreign key checked by the statement writes `kind: "FilmInsertLanguageMissing"`. The same foreign key, were it deferred, would give the response that member and the message no `kind` at all.

## Why

`OwnedConnections.commitWrite` rolls back and writes the failure messages (`endField`) before it throws the refusal into the fetcher, and only the fetcher's catch arm asks `ErrorRouter.claim` which handler takes it. Since R1167 a refused commit reaches the handlers as a `DataAccessException`, so a `GENERIC` catch-all on `RuntimeException` claims it as well as a `DATABASE` handler, and more fields meet the difference. R1228's INSERT node recorded it as left open.

## To settle

Whether the message is to carry the claim, which means claiming before the failure messages are written, or the exception is to stand. If it stands, `docs/manual/reference/directives/outbox.adoc` needs a sentence: it says every `$error` key is absent "when nothing claimed the failure", and that a refused commit writes `ERROR` messages, but not that a claimed one writes them without its error. Which of the two is Alf's or Filip's to decide.
