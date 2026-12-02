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

A field can return an object type built from the current context, with no join and no table of its own to reach it: `@construct(argMapping: "...")` names, on the left, fields of the target type and, on the right, what the current context holds, in the same path syntax `argMapping` has everywhere else. The case that asks for it is a federation stub. Opptak keeps a one-column view, `saksbehandling.tilordnet_personbruker (subjekt_id)`, with foreign keys into it from `sak` and `merknad`, only so a `@reference` path exists to `Personbruker`; with this the view and its keys go:

```graphql
type Personbruker implements Node
    @node(typeId: "20022", keyColumns: ["subjekt_id"])
    @key(fields: "id", resolvable: false) {
  id: ID! @nodeId
}

type Sak @table(name: "saksbehandling.sak") {
  saksbehandler: Personbruker @construct(argMapping: "id: tilordnet_subjekt_id")
}
```

`Sak.saksbehandler` is the `Personbruker` whose `id` is the node id encoded from `sak.tilordnet_subjekt_id`, and `null` where that is `null`. The supergraph resolves the rest of `Personbruker` from its owner as for any stub.

## Plan

To be worked out at Spec; the shape Alf set (2026-12-02):

- **Left-hand side: the target type's fields.** Each name is a field of the field's return type; a field not named has no value to construct it from and is refused, unless it resolves through its own directives without the parent's row.
- **Right-hand side: the current context, as in any `argMapping`.** On a `@table` parent, the parent row's columns; under a service or record parent, what that context binds. The value binds the left field as that field reads it: a `@nodeId` field takes its key column values and encodes them with the type's own `typeId`; a scalar field takes the value as it is.
- **No query.** The object is built from the parent's own select; the target needs no `@table`, and a `@table` it carries is not joined.
- **Refusals** to state: a left name that is no field of the target; a right path that resolves to nothing in the context; a `@nodeId` field bound to fewer or more values than its node's key columns; `@construct` beside `@reference` or `@splitQuery`.
- **Capture and store** follow the `argMapping` pairs already captured (`graphitron_argmapping_pair` / `_step`), with the construct site as their consumer, and the emitter reads the construct's bindings from the store.
- **Relation to R1220**, which encodes another subgraph's node id as a scalar `ID` from the row's columns: this builds the object instead, so the supergraph can resolve the owner's fields.
