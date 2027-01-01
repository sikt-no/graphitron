---
id: R304
title: "A field of an @error type is read by an accessor found at build, not by reflection at run time"
status: Backlog
theme: error-channel
bucket: architecture
depends-on: []
created: 2026-06-14
last-updated: 2027-01-01
---

# A field of an @error type is read by an accessor found at build, not by reflection at run time

Every fetcher is a named method on a generated fetchers class, the fields of an `@error` type
included: `ErrorTypeEmitter` emits one per field. But the method's body is still graphql-java's
reflective read. `ErrorTypeEmitter.readPropertyMethod` emits a `readProperty` helper that calls
`PropertyDataFetcher.fetching(name)` on the author's exception at run time, and each field's method
goes through it.

What that costs: the build does not know whether the author's class has the member. A field whose
name matches no getter, field or record component answers null on every request, and nothing says
so until someone notices. Every other read off an author's class is resolved when the schema is
built and refused there when the member is missing.

## What is wanted

The store finds the member of the backing class for each field of an `@error` type, as it does for
a field read off a service's object, and the emitter writes a direct call. A field with no member is
a stored defect with a fact document. `readProperty` and the `PropertyDataFetcher` import go from
`ErrorTypeEmitter`.

## What has to be answered at Spec

* Which classes back an `@error` type. A type may be mapped from several exception classes, and the
  member must exist on each, or on a common supertype the store can name.
* The fields the generator fills itself (`path`, `message` and the constraint-violation fields)
  keep their own reads; the item is about the author's members only.
* Whether a schema in FS has an `@error` field with no member today. If it does, the refusal is a
  breaking change and the field answers null there now.

## History

Filed 2026-06-14 as "Reify @error PayloadAccessor errors fetcher into a named method", out of R303,
against the walk's `ChildField.ErrorsField`, `Transport.PayloadAccessor` and
`AccessorResolution.Resolved`. Those are deleted, and the named method exists since the store emits
`@error` types. Rewritten 2027-01-01 against `ErrorTypeEmitter`, where the reflective read is what
remains. Alf, 2027-01-01.
