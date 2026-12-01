---
id: R1210
title: "A federation key declared resolvable: false may select a field read through a reference"
status: In Review
bucket: bug
priority: 3
theme: diagnostics
depends-on: []
created: 2026-11-26
last-updated: 2026-12-01
---

# A federation key declared resolvable: false may select a field read through a reference

## Goal

A federation `@key` declared with `resolvable: false` may select any field its type declares, including one read through a `@reference` path, so a subgraph can hand out references to an entity by a key it cannot look rows up by. Today generate refuses such a key with `KEY_FIELD_NOT_A_COLUMN`, a refusal whose own reasoning (an entity is resolved by matching the key's values against its table's columns) holds only for a key this subgraph resolves. `resolvable: false` tells the supergraph composer, the router-side step that merges every subgraph's schema, that another subgraph resolves the entity by that key, so this subgraph never looks a row up by it and no column match ever happens. When the item lands, sis restores the key it dropped to get past the refusal.

The schema the sis port to 10.0.0-RC58 hit, in sis `personProfil.graphql` (it fails the same way on trunk):

```graphql
type PersonProfil implements Node @table(name: "PERSON")
    @key(fields: "eierOrganisasjonskode fodselsnummer", resolvable: false)
    @key(fields: "id") {
  fodselsnummer: String @field(name: "FODSELSNR")
      @reference(path: [{table: "PERSON_FODSELSNUMMER", key: "PERSON__HAR__PERSON_FODSELSNUMMER"}])
}
```

```
Type 'PersonProfil': A federation @key selects a field that is not a column of the entity's own table,
a nested selection or a field read some other way, and an entity is resolved by matching its key's
values against that table's columns: key on fields that read the table's columns, or on the node's
own id alone. (fodselsnummer) [KEY_FIELD_NOT_A_COLUMN]
```

The minimal pair sits in the sakila shape the entity-key fact document (`graphitron-model/src/test/resources/facts/defects/entity-key.graphqls`) already uses: its `Film @key(fields: "languageName")`, a field read through `film_language_id_fkey`, stays refused, and the same key written `@key(fields: "languageName", resolvable: false)` is accepted.

The other key refusals keep applying to a non-resolvable key, since they hold whoever resolves it: `KEY_FIELD_MISSING` (a key naming a field the type does not declare, already pinned on a non-resolvable key by the fact document's `Course`) and `KEY_SELECTS_NOTHING`.

## Why lifting the refusal alone is not enough

The refusal is one arm of `graphitron_entity_key_entry_defect_rule` in `graphitron-model.sql`. It refuses a selection of a declared field that has no row in `graphitron_key_field_binding` (one row per key field that binds at the entity's own table: a column, the node's own id, or an `@accept` voucher), and it never reads the key's `resolvable` flag. "Binds nothing" covers more than a `@reference` field: a nested selection (`language { name }`), an `@nodeId` reference, the node's own id beside another field and a computed field all fall in the same arm. The `KEY_TYPE_NOT_TABLE_BOUND` arm of the same view already exempts a non-resolvable key through `COALESCE(k.resolvable, TRUE) = TRUE`, the precedent for this one.

Two readers assume today that every key on a generated entity binds in full, and both would turn the lifted refusal into a quieter failure:

- **The store reader.** `EntityKeyQuery.read` (graphitron) builds an entity's key alternatives, the keys the `_entities` dispatch tries a representation against, from `graphitron_key_field_binding`. `graphitron_key_field_binding_rule` writes rows for every authored key, resolvable or not, and no row for a field that binds nothing. So sis's key would draw one row, for `eierOrganisasjonskode`, and become an `Alternative.Direct` over that field alone: a key the entity does not have. A key none of whose fields bind is skipped by the `key.fields().isEmpty()` check instead. Every emitter skips a non-resolvable alternative, but `EntityTenantRouting.partnerOf` pairs a walk alternative with the store's `Direct` alternatives by field list without reading `resolvable`, so a partial key over the same fields as a resolvable one makes the pairing throw.
- **The walk.** `EntityResolutionBuilder` (graphitron), the classifier-side builder of the `entitiesByType` map, is retiring but still the source of two decisions: whether the entity dispatch is emitted at all (`EmitPlan`, `GraphitronSchemaClassGenerator`), and the tenant routing in a database-per-tenant build (`TenantBindingIndex.classifyEntityDispatch`, then `EntityTenantRouting.fromWalk`). Its `buildAlternative` returns null for any key with a field that reads no column, resolvable or not, and `build` then drops the whole type, reasoning that such a key is the store's refusal. With the refusal lifted, `PersonProfil`, resolvable by its `id` key, would leave the walk's entities: in a multi-tenant build its representations would be dispatched with no tenant routing, and nothing raises an error, because `fromWalk` iterates only the types the walk routes.

The design therefore states each key's resolved `resolvable` and whether it binds in full once in the store, has every reader take its keys from there, and makes the walk keep a type whose non-resolvable key does not bind.

## Implementation

**A stored relation of the entity keys.** Add `graphitron_entity_key` to `graphitron-model.sql`, with its `_rule` view, written by the entity key stage (`EntityKeyAlternatives.derive`) right after `graphitron_key_field_binding` and in the same clear-and-insert shape: the stage deletes the graph's rows and inserts the rule's, so a key the corpus no longer has leaves with the reading, and the `meta_relation` registration says so. Grain: one row per `@key` application, authored or minted, on a table-bound object type. Columns: the application's key (`graph_name`, `type_name`, `directive_name`, `ordinal`); `resolvable BOOLEAN NOT NULL`, resolved once: an authored key's as written, a minted key's as its minting rule states (`graphitron_minted_key.resolvable`), true where the author left it out; and `binds_in_full BOOLEAN NOT NULL`, whether every field the key selects binds at the type's table. Primary key on the application's key, a cascading foreign key to `graphitron_directive_application`, `CHECK (directive_name = 'key')`. The rule's `binds_in_full`: an authored key has at least one selection and no selection position without a binding row (the predicate the defect arm negates); a minted key has its one binding row, which an `@issue`'s voucher key never has. The grain is every key rather than only the keys that bind because the refusal below needs the resolved flag for exactly the keys that do not, and a relation filtered to the binding keys would leave it re-spelling `COALESCE(k.resolvable, TRUE)` beside the relation meant to state it (the fact model's finest-grain ruling, Alf, 2026-11-13). It is registered the way `graphitron_key_field_binding` is: a `meta_relation` row with the `entity-key-alternatives` owner and an example, the stage's relation list, and the rule pairing. This follows the fact model's ruling that a plain join several rules and readers build on is stored once (`docs/architecture/explanation/fact-model.adoc`, Alf, 2026-11-23): the defect arm, `EntityKeyQuery` and `graphitron_accept_key_rule` each evaluate it today.

**The refusal.** The `KEY_FIELD_NOT_A_COLUMN` arm refuses a declared selection with no binding row of an authored key whose `graphitron_entity_key` row is resolvable and does not bind in full, joined on the application's key. The exemption covers the whole arm, nested selections included: the arm's reason, that a row is found by matching the key's values against its table's columns, holds only for a key this subgraph resolves, and a nested selection fails it for the same reason a `@reference` field does. The arm keeps reading per-position absence from `graphitron_key_field_binding`, since its detail names the first field that does not bind. `KEY_FIELD_MISSING`, `KEY_SELECTS_NOTHING` and `KEY_ON_INTERFACE` are unchanged.

**The store reader.** `EntityKeyQuery.read` takes its keys from `graphitron_entity_key` where `binds_in_full`, rather than from every `@key` application, and the `resolvable` it reads is that relation's column, replacing its `coalesce(ke.RESOLVABLE, mk.RESOLVABLE, inline(true))`. A key the reader receives then binds in full, so the `key.fields().isEmpty()` skip goes. `keySources`' "reads no column" throw stays, because binding in full is not reading columns: a node's own `id` binds `NODE_ID` and has no `graphitron_occurrence_column` row, and the store does not refuse an `@accept` whose vouchers decode onto such a key (an `@accept` leaving `key:` out on a `@node` type whose one authored resolvable key is `@key(fields: "id")`). The throw is what turns that case into a message naming the key rather than a `NullPointerException` from `KeySource.Lookup`; refusing the case in the store, which the defects-as-facts rulings call for, is R1225, and this item does not widen what reaches the throw. Which types are entities is unchanged: the outer query's "carries a `@key` application, or is a node served by its id" stays, so an entity whose only key is a non-binding non-resolvable one is listed with no alternatives and `resolvable()` false, as an all-stub entity is today. `EntityTenantRouting.partnerOf` matches only resolvable store alternatives, since a walk slot is only ever resolvable.

**The accept key rule.** `graphitron_accept_key_rule` reads the candidate keys from `graphitron_entity_key` where `resolvable` and `binds_in_full` are true, still only an authored application's, in place of its join to `graphitron_ast_federation_key_entry` and its two count comparisons against `graphitron_key_field_binding` standing in for "binds in full". What it decides is unchanged: a resolvable key that does not bind is refused, so it never appears there. The comment above `graphitron_accept_key` says "a field binding nothing is refused as a key", which stays true only of a resolvable key; it is reworded to say the keys come from `graphitron_entity_key`.

**The walk.** `EntityResolutionBuilder.build` skips a non-resolvable key it cannot build an alternative for, giving it no alternative and keeping the type; a resolvable key that does not resolve still drops the type, which only a refused graph can reach. A key the walk cannot build is one with a field that reads no column or one `FederationKeyFieldsParser.parse` rejects, and the parser rejects every nested selection (`nested selections are not supported`), so `buildAlternative` reads the key's `resolvable` before it parses, and both failures of a non-resolvable key are the skip. Skipping shifts no index that crosses to the store: `TenantBindingIndex` numbers its slots in the walk's own list, `fromWalk` reads them back from that list, and the pairing to the store is by content. The class javadoc's "Refusals" paragraph is rewritten to match. `EntityTenantRouting.fromWalk` gains the enforcer whose absence would have hidden this: a resolvable store entity the walk has no entry for throws, naming the type, so the walk and the store can no longer disagree silently on which entities exist. Every way the store makes an entity resolvable has a walk counterpart today: an authored resolvable key is on the assembled type the walk reads, the minted node key and a node served by its id are the walk's resolvable node type, and a minted `@accept` key comes with the authored resolvable key it decodes onto. A type whose only key is minted by `@issue` is a store entity with no resolvable alternative, which the enforcer does not ask about. The enforcer runs only where `fromWalk` does, in a multi-tenant build, so the sakila example's multi-tenant graphs (`multitenant.graphqls`, `converted-tenant.graphqls`) are where a divergence this reasoning missed would surface; one that proves legitimate is named in the check, not answered by dropping it. The enforcer backstops the tenant reader alone. The walk's two other readers, `EmitPlan` and `GraphitronSchemaClassGenerator`, decide from `entitiesByType` whether the dispatch is emitted, in every build, and nothing checks them against the store; this item keeps them in agreement by keeping `PersonProfil` in the walk, and moving those decisions onto `EntityKeyQuery.read` is the builder's named retirement step, not this item's.

**Prose.**

- The diagnostic catalogue's message for `KEY_FIELD_NOT_A_COLUMN` (the `INSERT` into the catalogue in `graphitron-model.sql`) and the guidance fragment `graphitron-model/src/main/resources/no/sikt/graphitron/model/defects/KEY_FIELD_NOT_A_COLUMN.adoc` both say "a federation @key" with no exemption. Each becomes a resolvable key's rule, and the fragment's next step gains "or mark the key `resolvable: false` when another subgraph resolves the entity by it".
- The view's `COMMENT ON VIEW` and its `meta_relation` description row give `@key(fields: "titel")` as the `KEY_FIELD_NOT_A_COLUMN` example. In the fact document that name is undeclared and pinned as `KEY_FIELD_MISSING`, so the example is replaced with `@key(fields: "languageName")` on a film type whose `languageName` reads language's column through a `@reference` path, which the fact document pins. The view's leading comment, which states the rule ("each field it selects binds a column of that table"), gains the exemption.
- The user manual gains the exemption in four places: the `KEY_FIELD_NOT_A_COLUMN` row in `docs/manual/reference/federation.adoc`, and in `docs/manual/how-to/federation-keys.adoc` the paragraph listing what cannot participate in a key, the authored-id paragraph's "A compound key that includes the node's own `id` is refused with `KEY_FIELD_NOT_A_COLUMN`", and the "Keys must list columns of the type's own table only" bullet. The how-to's `resolvable: false` section gains one sentence saying why: this subgraph never looks a row up by such a key, it only serves the key's fields on the references it returns, which the router reads to build the representation it sends to the subgraph that resolves the entity.

The user-visible behaviour is a refusal relaxed, so its first-client docs are the manual edits above; no new directive or argument appears.

## Tests

- **The refusal, at the fact store.** `graphitron-model/src/test/resources/facts/defects/entity-key.graphqls` gains a type in the PersonProfil shape on sakila's film, a resolvable key over a column beside non-resolvable keys over a path field and a nested selection:

  ```graphql
  # The path field and the nested selection Film is refused for, in keys another subgraph resolves:
  # this one never looks a row up by them, so nothing is matched against film's columns.
  type FilmReference @table(name: "film")
      @key(fields: "filmId")
      @key(fields: "filmId languageName", resolvable: false)
      @key(fields: "language { name }", resolvable: false) {
    filmId: Int @field(name: "film_id")
    language: Language @reference(path: [{key: "film_language_id_fkey"}])
    languageName: String @field(name: "name") @reference(path: [{key: "film_language_id_fkey"}])
  }
  ```

  The defect claim is unchanged, so no row for `FilmReference` is the evidence. The `graphitron_key_field_binding` claim gains `FilmReference`'s rows for ordinals 0 and 1 at the `filmId` position, showing the bindings still state how each field binds whatever the key's fate. A new `graphitron_entity_key` claim lists `FilmReference`'s three keys with `resolvable` and `binds_in_full`: ordinal 0 true and true, ordinals 1 and 2 false and false. It also lists `Film`'s keys, whose resolvable keys that do not bind are the ones the defect claim refuses.
- **The relation and the reader, on a generated graph.** `graphitron-model/src/test/resources/facts/scenarios/entity-key-alternatives.graphqls` gains a third key on its `Rental`, `@key(fields: "rentalId inventoryId customerEmail", resolvable: false)` with `customerEmail: String @field(name: "email") @reference(path: [{key: "rental_customer_id_fkey"}])`, whose binding fields equal the resolvable key 0's: the shape that made `partnerOf` collide. The scenario gains a `graphitron_entity_key` claim (every key there, the minted node keys included, with `resolvable` resolved; the new key alone with `binds_in_full` false) and its `graphitron_key_field_binding` claim gains the new key's two rows. `EntityKeyQueryTest.aKeyOverColumnsPairsEachFieldWithItsColumnInKeyOrder` keeps asserting exactly `Key(0)` resolvable and `Key(1)` not, which now also says the new key contributes no alternative. `GraphitronTypeEntriesTest` and `VoucherRuntimeGateTest` read the same scenario and are re-run against it.
- **The walk.** `EntityResolutionBuilderTest` gains a case beside `keyNotResolvable_carriesResolvableFalseThrough`: a table type with a resolvable column key, a non-resolvable key over a `@reference` field and a non-resolvable nested key (`language { name }`) gets an entity resolution holding the resolvable alternative alone. A unit test on `EntityTenantRouting.fromWalk` pins the new throw for a resolvable store entity the walk lacks.
- **End to end.** In `graphitron-sakila-example`'s `federated-schema.graphqls`, `City` gains `countryName: String @field(name: "COUNTRY") @reference(path: [{key: "city_country_id_fkey"}])` and `@key(fields: "cityId countryName", resolvable: false)`. `FederationEntitiesDispatchTest` gains two cases. A `City` representation carrying the non-resolvable key's fields, `cityId` and `countryName`, resolves its row: the dispatch skips the non-resolvable alternative and the most specific resolvable one the representation covers is `cityId`, so the type is still an entity with its dispatch and the extra field is not matched. A `City` representation carrying `countryName` alone matches no resolvable alternative and yields a `null` slot with no error, as `entities_compoundKey_partialMatchYieldsNullSlot` pins for `FilmActor`; it is not `Language`'s case, whose type has no resolvable key and so gets `null` with the "Cannot resolve entity" error. `FederationBuildSmokeTest`'s served-SDL check asserts the non-resolvable key reaches `_service { sdl }`.

## Implementation notes

Shipped at `d4905db`. Where the implementation departs from the plan above, or settles something it left open:

- **The rule is a file, not a view.** The entity key stage's rules moved to rule text before this item was taken up, so `graphitron_entity_key_rule.sql` sits beside its siblings under `graphitron/entity-key-alternatives/` and is written through `RuleText.write`; no `meta_stage_rule` row, as none of the stage's siblings has one. The relation has a grain of its own, `entity-key`, and a second cascading foreign key to `graphitron_tabletype`, so "table-bound" holds by construction.
- **The `titel` example is gone already.** The defect rule's `COMMENT ON VIEW` went with the move to rule text, and no `meta_relation` row carries the example, so only the rule file's leading comment gained the exemption.
- **The refusal's join.** On the principles architect's advice the `KEY_FIELD_NOT_A_COLUMN` arm joins `graphitron_entity_key` (resolvable and not binding in full) in place of its `graphitron_tabletype` join rather than beside it; an entity key row already implies a table-bound object type.
- **The accept key rule** reads its candidates and the `key_fields IS NULL` arm's "no other resolvable key" check from `graphitron_entity_key`, so its join to `graphitron_ast_federation_key_entry` is gone. Its two count comparisons stay: with `binds_in_full` they compare field sets, which is what remains for them to decide.
- **Prose beyond the plan.** `graphitron_key_field_binding`'s `meta_relation` rationale names `graphitron_entity_key` among the relations stating what an alternative carries, and the how-to's `resolvable: false` section gains a short `City` example over a path field.
- **Raised by the architect and left out:** moving `SESSION_PROJECTION_PATH_UNSUPPORTED`'s `COALESCE(ke, mk, TRUE)` onto `graphitron_entity_key`. The open question below already puts that reader out of this item's scope.

Verification: `mvn install -Plocal-db -T 1C` green on `d4905db`. The tests the Tests section names all ran there: the two fact documents (`FactExpectationTest`), `EntityKeyQueryTest`, `GraphitronTypeEntriesTest`, `VoucherRuntimeGateTest`, `EntityResolutionBuilderTest`, the new `EntityTenantRoutingTest`, `FederationEntitiesDispatchTest` and `FederationBuildSmokeTest`.

## Other solutions we've considered

- **Lift the arm and leave the readers.** The failure moves downstream and goes quiet, as the section above shows; rejected.
- **Store only the keys that bind in full.** The relation would be smaller, but the refusal reads the resolved `resolvable` of exactly the keys it would leave out, so the arm would spell the resolution again beside it, and the relation could never become the home of the resolved flag for the other readers.
- **Decide "binds in full" in `EntityKeyQuery` at read time.** A `NOT EXISTS` over `graphitron_ast_federation_key_selection_entry` in the reader would work, but it would be the third place the predicate is spelled, beside the defect arm and the accept key rule's count comparison, which is what the fact model's stored-once ruling exists to stop.
- **Keep non-resolvable keys out of the alternatives altogether**, retiring `Alternative.resolvable()` and every emitter's skip. A node with `@key(fields: "id", resolvable: false)` today gets a non-resolvable node id alternative, and that alternative is what stops the synthetic resolvable one being added, so dropping it would make `Query.node` and `_entities` start resolving the node. The fact model rules `Query.node` and `_entities` separate lookups (2026-11-12), and untangling that double duty is its own item, not this one.

## Open questions for Alf and Filip

- `KEY_FIELD_MISSING` checks only a selection's first segment, so with the exemption the inner names of a non-resolvable nested key (`language { nmae }`) go unchecked by graphitron and are left to supergraph composition. The spec accepts that; say so if graphitron should check them.
- `resolvable` is re-derived in about nine places in two spellings: most read `COALESCE(k.resolvable, TRUE)` off `graphitron_ast_federation_key_entry`, while `graphitron_type_schema_reach_rule` and at least one other rule test the argument's `value_sdl = 'false'`. `graphitron_entity_key` carries the resolved flag for every key on a table-bound object type, so it is their natural home; moving those readers onto it is left out of this item. Within the entity key stage that includes `KEY_TYPE_NOT_TABLE_BOUND`, whose keys sit on types with no table and so have no row here, `SESSION_PROJECTION_PATH_UNSUPPORTED` with its own three-way `COALESCE`, and the `VOUCHER_ACCEPT_*` arms.

## Reviewer findings

### Round 1 (Spec → Ready): request revisions

Reviewer session `session_01FY5Uvt4XZrkPt6APSqrScV`, 2026-12-01.

The goal is clear and viable, and the design fits: one stored relation for "this key binds in full", following the stored-once ruling, with the defect arm, `EntityKeyQuery` and `graphitron_accept_key_rule` reading it. Every file, class, test and relation the spec names exists under that name. Two claims about code do not hold, and one of them is a test that would fail as written (question 1, viability against the code as it stands). The third point is the same failure the spec sets out to prevent, left open in the walk (question 2).

1. **`keySources`' "reads no column" throw is not made dead by `graphitron_entity_key`.** The spec reasons that every key in the new relation is complete, so the throw goes. But "binds in full" admits a `NODE_ID` binding, and `graphitron_occurrence_column` holds only `COLUMN` bindings (`CHECK (kind = 'COLUMN')`), so a node's own `id` key reaches `keySources` with a null column. Nothing in the store refuses an `@accept` that leaves `key:` out on a `@node` type whose one authored resolvable key is `@key(fields: "id")`: `graphitron_accept_key_rule` picks it, and none of the `VOUCHER_ACCEPT_*` arms looks at how the key binds. Today generate stops at that throw with a message naming the key. Without the throw it fails with a bare `NullPointerException` from `KeySource.Lookup`'s `requireNonNull`. To satisfy this, keep the throw. Or give that case a store refusal of its own and say so, which is new scope the author decides on. Either way, drop "complete by construction" as the reason.

   *Response:* the throw stays. "The store reader" now states why: binding in full is not reading columns, and the throw covers an `@accept` decoding onto a node id key. Only the `isEmpty` skip goes. On the principles architect's advice the store refusal is not an open question, since the defects-as-facts rulings already place it in the store; it is filed as R1225, which carries the one question that is open (refusal or `UNSUPPORTED` deferral).

2. **The end-to-end "null with no SELECT" case cannot pass as described.** `City`'s non-resolvable key is `cityId countryName`, a superset of its resolvable `cityId` key. A representation carrying that key's fields carries `cityId`, and the dispatch picks the most specific resolvable alternative the representation covers. `entities_mostSpecificTieBreak_selectsCompoundOverSimple` pins this, and so does `federation-keys.adoc`'s "The dispatcher skips the alternative". So that representation resolves the city row; it does not yield null. The comparison to `Language` also misleads: `Language` has no resolvable key, so its representation gets null *and* the error `Cannot resolve entity with __typename 'Language'.`, while a resolvable `City` with no matching alternative gets a null slot and no error. To satisfy this, restate what the second case pins: for example, that a `{cityId, countryName}` representation resolves through the `cityId` key, or that one carrying only `countryName` yields null with no error and no SELECT. If the non-resolvable key is meant to share no fields with the resolvable one, change the key.

   *Response:* the key stays a superset of `cityId`, which is the more telling shape. "End to end" now pins that a `{cityId, countryName}` representation resolves through the `cityId` key, and that one carrying `countryName` alone yields a `null` slot with no error, which it distinguishes from `Language`'s case. The no-SELECT claim is dropped.

3. **The walk still drops a type over a non-resolvable nested key.** The spec exempts nested selections in the store (`FilmReference`'s `language { name }`). But `EntityResolutionBuilder.buildAlternative` calls `FederationKeyFieldsParser.parse` before it reads `resolvable`, and the parser throws on a nested selection (`nested selections are not supported`). The builder maps that throw to null, and `build` then drops the type. So a resolvable type with a non-resolvable nested key leaves the walk's entities: the quiet failure the spec's "The walk" section exists to stop, caught only by the new `fromWalk` enforcer and only in a multi-tenant build. The walk's test covers only the `@reference` shape. To satisfy this, have the walk skip a non-resolvable key that does not parse, the same way it skips one that reads no column, and add a nested key to the `EntityResolutionBuilderTest` case.

   *Response:* "The walk" now has `buildAlternative` read `resolvable` before it parses, so a non-resolvable key is skipped whether the parser rejects it or a field reads no column. The `EntityResolutionBuilderTest` case gains a `language { name }` key beside the `@reference` one.

Non-blocking:

- In the Prose section, "The view's leading comment … give `@key(fields: "titel")`": the leading comment above `graphitron_entity_key_entry_defect_rule` does not carry that example. Only the `COMMENT ON VIEW` and the `meta_relation` description row do. The leading comment still needs the exemption.

  *Response:* corrected. The leading comment gains the exemption, and the example's replacement names only the two places that carry it.
- `federation-keys.adoc` has a fourth sentence in scope: the paragraph on authored `@key(fields: "id")` refuses "a compound key that includes the node's own `id`" with `KEY_FIELD_NOT_A_COLUMN`. Under this item that refusal also applies only to a resolvable key.

  *Response:* added. The manual edits now name four places.
- The new `fromWalk` enforcer, "a resolvable store entity the walk has no entry for throws", is a new invariant across every multi-tenant build. Check it against the cases where the two sources legitimately differ today before you rely on it. One example is an entity the store makes resolvable only through the synthesised node id alternative.

  *Response:* "The walk" now lists each way the store makes an entity resolvable, with the walk's counterpart for each, including the node id case. It also says where a divergence that reasoning missed would surface, the sakila example's multi-tenant graphs, and that the check names a legitimate divergence rather than being dropped.
