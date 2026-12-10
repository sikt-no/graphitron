---
id: R1255
title: "A cold capture costs close to what a warm one does"
status: Backlog
bucket: dx
priority: 4
theme: dev-loop
depends-on: []
created: 2026-12-10
last-updated: 2026-12-10
---

# A cold capture costs close to what a warm one does

## Goal

A capture into an empty fact store costs close to what a capture into the previous run's store
costs, so a build gains little by keeping its store between runs. The *fact store* is the H2
database a run captures the schema, the jOOQ catalog and the classpath into before the generator
reads it. A *cold* capture starts from an empty store; a *warm* one reopens the store an earlier run
left and skips what it can vouch is unchanged. Today the gap is large on this repository: one
`graphitron:generate` execution of `graphitron-sakila-example` rerun without `clean` takes 24.0 s
warm against 32.9 s cold, and the module's eleven executions take 90.7 s when executions two to
eleven start warm against 111.8 s when every one starts cold. Closing that gap is what lets R1248
hold `generate` and `validate` stores in memory without making either case slower; the item is
done when R1248's subjects 2 and 3, re-measured cold in memory, show no regression outside the
spread against the file store.

## Where the gap is

R1248's pricing (2026-12-10, trunk `d74b6ce`) counted execution samples under
`ModelCapture.capture` on one rerun pair, `settings=default`, so a count rather than a profile: 963
cold in memory against 465 warm on file. By gatherer, cold against warm: `GraphitronAstCapture` 593
against 415, `CodeCapture` 199 against under 3, `GraphQLAstCapture` 50, `ClasspathSourceCapture` 34
against 3, `JooqFactCapture` 26 and `FederationCapture` 25, the last three against under 3 each. So
`CodeCapture` and the graphitron AST anchoring are the two to start from; the classpath and catalog
readings are small. The method and the measuring harness are R1248's "Pricing first" section.

## Relation to other items

* **R1248** (Spec) depends on this: Alf and Filip chose, on 2026-12-10, to make cold capture cheaper
  first rather than accept the regression.
* **R1131** (In Progress) names what leads a capture now as H2 planning statements cold in each new
  store, 29 to 44% of capture samples. An in-memory store is a new store on every run, so that lever
  serves this goal too; whoever specs this item reads R1131's steps 44 and 17 first and claims only
  what they leave, rather than a second attack on the same statements.
