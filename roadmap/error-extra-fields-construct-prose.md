---
id: R1272
title: "error.adoc says every extra field is read from the exception, which a @construct of texts is not"
status: Backlog
bucket: cleanup
priority: 7
theme: error-channel
depends-on: []
created: 2026-12-16
last-updated: 2026-12-16
---

# error.adoc says every extra field is read from the exception, which a @construct of texts is not

## Goal

The user manual and the sakila example describe R1266's constant fields accurately. Today `docs/manual/reference/directives/error.adoc` § "Extra fields" still opens with "Each extra field is read from the matched exception ... through a getter", which a field built by a `@construct` of texts is not. The section further down ("Fields that are the same for every error") and the Constraints bullet state the new case correctly, so the opening sentence contradicts them. R1266's spec promised the sentence would become "An extra field is read from the matched exception, unless it is built by a `@construct` of texts", and the delivery left it unchanged. Two smaller inaccuracies sit beside it. The comment on `Feilnavn` in `graphitron-sakila-example`'s `schema.graphqls` says `GraphQLQueryTest` reads the type, and it does not. And `OutboxFailureExecutionTest` asserts the response's `navn` on `FilmInsertLanguageMissing` and `FilmWriteInvalid` but not on `FilmInsertValueMissing`, whose constant is checked only through the outbox in `OutboxFailureCompanionTest`. That falls short of the spec's "selecting `navn { nb nn en }` on each union member".
