---
id: R1232
title: "@construct builds a type from the current context through argMapping"
status: Spec
bucket: feature
priority: 4
theme: nodeid
depends-on: []
created: 2026-12-02
last-updated: 2026-12-02
---

# @construct builds a type from the current context through argMapping

## Goal

A field can return an object type built from the current context, with no join and no table of its own to reach it. `@construct(argMapping: "...")` names, on the left, the values the target type reads (the names its fields' directives read, such as a key column) and, on the right, what the current context holds, in the same path syntax `argMapping` has everywhere else. The case that asks for it is a federation stub. Opptak keeps a one-column view, `saksbehandling.tilordnet_personbruker (subjekt_id)`, with foreign keys into it from `sak` and `merknad`, only so a `@reference` path exists to `Personbruker`; with this the view and its keys go (Alf, 2026-12-02):

```graphql
type Sak @table(name: "saksbehandling.sak") {
  saksbehandler: Personbruker @construct(argMapping: "subjekt_id: tilordnet_subjekt_id")
}

type Personbruker @key(fields: "id", resolvable: false) {
  id: ID @nodeId(typeId: "20022", keyColumns: ["subjekt_id"])
}
```

`Sak.saksbehandler` is a `Personbruker` whose `subjekt_id` is the parent row's `tilordnet_subjekt_id`, so its `id` is the node id the owner issues for that key (R1220's `@nodeId(typeId:, keyColumns:)`), and the field is `null` where the value is `null`. The supergraph resolves the rest of `Personbruker` from its owner as for any stub. A shorthand may state the same stub on the type (Alf: "we might want to support"):

```graphql
type Personbruker @node(typeId: "20022", keyColumns: ["subjekt_id"], resolvable: false)
```

## Plan

To be worked out at Spec; the shape Alf set (2026-12-02):

- **Left-hand side: what the target reads.** Each name is a value one of the target type's fields reads by name, such as the key column a `@nodeId(typeId:, keyColumns:)` field encodes; the target needs no `@table`. A field of the target that reads a name the mapping does not give has no value to be constructed from, and is refused.
- **Right-hand side: the current context, as in any `argMapping`.** On a `@table` parent, the parent row's columns; under a service or record parent, what that context binds. The target's fields then read the constructed values as they would a row's columns: a `@nodeId(typeId:, keyColumns:)` field encodes its key columns' values with that `typeId`, a plain field takes its value as it is.
- **No query.** The object is built from the parent's own select; the target needs no `@table`, and a `@table` it carries is not joined.
- **Refusals** to state: a left name that is no field of the target; a right path that resolves to nothing in the context; a `@nodeId` field whose key columns are not all named; `@construct` beside `@reference` or `@splitQuery`.
- **Capture and store** follow the `argMapping` pairs already captured (`graphitron_argmapping_pair` / `_step`), with the construct site as their consumer, and the emitter reads the construct's bindings from the store.
- **The shorthand.** `@node(typeId:, keyColumns:, resolvable: false)` on a type with no `@table` states the stub's `id` field and its `@key(fields: "id", resolvable: false)` in one directive; whether to support it is open.
- **Relation to R1220**, which encodes another subgraph's node id as a scalar `ID` from the row's columns: this builds the object instead, so the supergraph can resolve the owner's fields.
