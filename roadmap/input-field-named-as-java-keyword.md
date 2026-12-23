---
id: R1295
title: "An input field named as a Java keyword generates"
status: Backlog
bucket: bug
priority: 5
theme: codegen-correctness
depends-on: []
created: 2026-12-23
last-updated: 2026-12-23
---

# An input field named as a Java keyword generates

## Goal

An input type may declare a field whose GraphQL name is a Java keyword, such as `class`, `new` or `default`, and the build generates code for it. Today the generator crashes on such a schema with `IllegalArgumentException: not a valid name: class`, no position and no diagnostic, though GraphQL allows the name and nothing refuses it.

## Where it fails

`InputRecordGenerator.buildClassSpec` names the generated input class's Java field, constructor parameter and accessor after the GraphQL field, unescaped. Reproduced by an input field `class: [String] @field(name: "description")` on the filter of a `Query` field. `FacetsEmitter.memberName` escapes the same names for the facets records, `Object`'s own methods among them; whether an accessor named `hashCode` or `getClass` fails here too is untested. The output side is unchecked.
