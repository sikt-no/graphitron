---
id: R267
title: "No graphitron code, generated or its own, suppresses a deprecation for removal"
status: Spec
bucket: tech-debt
priority: 4
theme: nodeid
depends-on: []
created: 2026-06-01
last-updated: 2026-12-30
---

# No graphitron code, generated or its own, suppresses a deprecation for removal

## Goal

The day jOOQ removes `DataType.convert(Object)` or `Internal.fieldsRow`, no consumer's build and no build of ours stops on it: neither the code Graphitron generates nor Graphitron's own code carries `@SuppressWarnings("removal")`, and both still compile clean under `-Xlint:all -Werror`. No value a node id, a connection cursor, a tenant argument or a federation key decodes to changes.

Today three places hide a method jOOQ has marked for removal, and a suppressed removal is a compile break with its warning taken away. Two of the three are in generated code, so the break would land in every consumer's build at their next jOOQ upgrade, not in ours.

## The rule, a candidate for sign-off

"A deprecation for removal is fixed at its source, never suppressed" is on no principles page. It stands in this item's first version (2026-06-01) and in R466 as Alf's word of 2026-12-26, and the nearest written text is the root pom's comment on the warning ratchet. A check that fails the build for a rule no page states is a rule in tests only, so the item puts the sentence in `development-principles.adoc` with an "Enforced by" line naming the two checks below, for Alf or Filip to sign off at the gate.

## Where the suppressions are

- **`ColumnValues`**, the generated class that answers whether a decoded value is a value of its column, and which one. `ColumnValuesClassGenerator` puts the suppression on the class for three calls: `type.convert(input)` in `trip`, the method that follows a value through the column's converter and back, and `SQLDataType.LOCALDATETIME.convert(value)` and `sql.convert(value)` in `databaseValue`, which parses a cursor element as the column's database type.
- **`NodeIdEncoder`**, the generated class that writes and reads node ids. `NodeIdEncoderClassGenerator` puts the suppression on the class for one statement in `decodeInto`, the method that decodes an id's key values into a record the caller hands over: where the record already holds a value for a key column, it compares `column.getDataType().convert(...)` of the held value and of the decoded one, and throws `ColumnConflict`, the signal that two inputs disagree on one column, where they differ. The per-type `decode<Type>` methods no longer call `convert`; they cast through the column's own type. The comment above the suppression still blames `requireColumnAgreement`, which coerces through `ColumnValues.fromWire` and not through `convert`.
- **`JooqCatalog.embeddableFactsOf`** in `graphitron-model`, which reads the columns an embeddable covers (an embeddable is a jOOQ field that stands for several columns of a table as one value) through `Internal.fieldsRow`.

`DataType.convert(Object)` is deprecated for removal since jOOQ 3.20: its javadoc says it does not go through `Configuration.converterProvider()`, gives a converter no context, and promises nothing for user-defined types. `Internal.fieldsRow` is deprecated for removal since 3.16. Both are still present in 3.21.10. A search of every `.java` file and pom outside `target/` finds `removal` in these three places and nowhere else; the other `deprecation` suppressions hide plain deprecations, not removals.

## Implementation

**`ColumnValuesClassGenerator`.** The generated class already coerces without `convert` in two methods: the private `coerced(value, type)` and the public `fromWire`, both `DSL.val(value, type).getValue()`, the first answering `null` where jOOQ refuses the value. `DSL.val(Object, DataType<T>)` is public, not deprecated, and present in jOOQ 3.20, the oldest the generated code accepts. For a plain value it answers what `convert` answers: in 3.21.10 `DSL.val0` calls `type.convert(value)` and wraps the result, departing only for an input that is itself a `QualifiedRecord` or a `Val`, which no call here passes. A comparison on jOOQ 3.20.11 over twelve data types, one of them converted, and thirteen inputs, null and unparseable text among them, gave the same value or the same exception class in all 156 cases.

So the three `convert` calls go through that same coercion and add no third spelling of it: each calls `coerced` where answering `null` on a refusal is what the site does today (`trip` catches the same two exceptions, and `databaseValue` falls back to the plain parse when the date-time parse refuses), and where a site must let the exception through, `coerced` and `fromWire` are built on the one method it calls. The class's suppression goes. The generator's class javadoc describes `convert` in the paragraph on the column trip and in the bullets on `exact`, `fromDatabase` and `literal`; each says what the code then does.

**`NodeIdEncoderClassGenerator`.** In `decodeInto` both operands are already values of the column's own type. The decoded value comes from `decodeColumns` through `ColumnValues.exact` and is the canonical value, never null. The held value is written by generated code in three ways, each typed: `fromArray` of a `ColumnValues.fromWire` result, `set(field, null)`, or an earlier `decodeInto`. `AbstractDataType.convert` hands back an object whose class is the column's type, and null for null, so the two calls change nothing, and `NodeIdDecodeEmitter.agreeing` already compares the same two things with `Objects.equals` alone. The comparison becomes `Objects.equals(into.get(column), values[i])`, and the suppression and its comment go.

Two things the implementer settles before relying on that, by test: a key column with a converter, and a held value whose class is a subtype of the column's type. Should either differ, the comparison coerces both sides through `ColumnValues.fromWire`, as `requireColumnAgreement` does, and no new method is added to `ColumnValues` for it. `decodeInto` is public in the generated class: a hand-written caller that put a value of another class into the record through an erased field gets `ColumnConflict` where the values agreed after conversion before, which the changelog says.

**`JooqCatalog.embeddableFactsOf`.** `embeddable.getDataType().getRow()`, which is the whole body of `Internal.fieldsRow` in 3.21.10, is public, not deprecated, and present in 3.20.11. `removal` leaves the method's suppression. The javadoc's two sentences that `Internal.fieldsRow` reads the columns back and that jOOQ offers no other way to them are replaced by what the method does.

What jOOQ does when it removes `convert` is not settled here. `DSL.val` will still coerce, by whatever jOOQ then does, and if a value changes, `ColumnValuesTest` says so at that upgrade, as a difference to judge and not as a build that does not compile.

## Tests

- `GeneratedSourcesLintTest` in `graphitron-sakila-example`, the class of generator-hygiene rules over emitted source text that already holds that generated sources use no `var`, also holds that none names `removal` in a `@SuppressWarnings`. No compiler flag can hold it, the annotation being what silences the compiler, and the annotation is not kept in the class file. The rule reads the source as written and not through the class's `maskCommentsAndLiterals`, which blanks string literals and `"removal"` with them; it skips comment lines as the `var` rule does, and it has the file floor the other rules have, so an empty tree does not pass. A rule of this kind is in order (Alf, 2026-12-30: "Denne typen tester er ok."): R1228's "No test reads generated Java as text" is about assertions on what a generated body does, and a hygiene rule over emitted text is not one.
- Graphitron's own sources, main and test, are held by a `check-*` of the roadmap tool run on every build, beside `HeapPinCheck` and `CoverageAgentWiringCheck`, since a rule over the whole reactor has no module of its own.
- `NodeIdDecodeIntoTest` in `graphitron` already decodes into a record with an agreeing and a conflicting held value. It gains the two cases above: a key column with a converter, and a held value of a subtype.
- `ColumnValuesTest` in `graphitron-sakila-example` is the direct test of the generated `ColumnValues` and passes unchanged, as do `JooqCatalogLayoutTest` for the embeddable's columns and the full build under `-Xlint:all -Werror`.

## Not in this item

- The upgrade to jOOQ 3.21 is R466. Neither item waits for the other.
- The generated `requireColumnAgreement` has no caller in `graphitron/src/main` outside its own generator. Whether it is dead is not looked into here.

## Retired vocabulary

- `Internal.fieldsRow`
- `type.convert(`
- `suppressRemoval`

## Other solutions we've considered

- **`DataType.getConverter()`**, which the deprecation note points to. A converter goes from the database type to the user type; it does not take text or a number of another class, which is what a node id's slot and a cursor's element are.
- **`Record.fromArray` on a scratch record**, as the input records' decode helpers do. It coerces through the record's configuration, but costs a record per value where a value is all that is wanted, and `databaseValue` coerces to a data type that is no column of any table.
- **Graphitron's own coercion.** It would have to follow jOOQ's rules for every type a key or a sort column can have, and would drift from them.
- **A new public method on `ColumnValues` for `decodeInto`'s comparison.** It would be a third way to say that two values agree as values of a column, beside `requireColumnAgreement` and `NodeIdDecodeEmitter.agreeing`, where the comparison needs no coercion at all.
