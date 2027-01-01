package no.sikt.graphitron.rewrite;

import no.sikt.graphitron.rewrite.test.tier.UnitTier;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The command-migration ratchets: "a command-based emitter takes no {@link GraphitronSchema}"
 * made mechanical, installed at the measured current counts so the boundary can only move in the
 * stated direction. Each count carries its counting rule here, in the pattern constants, because
 * a number whose derivation does not travel with it gets re-derived differently by the next
 * reader; these patterns are the definition, not an approximation of one.
 *
 * <ul>
 *   <li><b>Primary</b>: {@code generate} entry points under {@code rewrite/generators/} that take
 *       the model. Entry points only; the non-entry-point helpers in {@code generators/} that
 *       also take the model are out of scope until their family migrates. Drives to zero as
 *       families move onto command relations.</li>
 *   <li><b>Secondary</b>: leaf-naming dispatch sites under {@code rewrite/generators/}, counted
 *       as {@code instanceof} matches and {@code case} patterns over the seven sealed hierarchies
 *       named in {@link #LEAF_HIERARCHIES}, as two separate figures because they move at
 *       different times. Falls family by family; a migrated family's dispatch relocates into a
 *       producer rather than disappearing.</li>
 *   <li><b>Tertiary</b>: the same two greps inside {@code plan/}. This one is expected to rise
 *       while producers are fed by leaf dispatch and to ratchet back to zero when the fact-visitor
 *       engine re-sources them, so its pin moves in both directions, consciously, one slice at a
 *       time. It exists to make a stalled relocation a flat line on a named number.</li>
 * </ul>
 *
 * <p>For new code the same boundary is structural rather than ratcheted:
 * {@link PackageImportDirectionTest} keeps the emit library out of {@code command} and {@code
 * plan} and restricts {@code render}'s legacy-tree imports to the borrowed ref dial, which covers
 * the render-side half of the rule (a renderer reads the refs riding the rows, never the schema
 * or a fact hierarchy).
 *
 * <p>When a count drops, lower its pin in the same commit; never raise the generators-side pins.
 */
@UnitTier
class CommandSeamRatchetTest {

    /**
     * Entry points in {@code generators/} still taking the model. Ratchets down to zero.
     * Lowered 24 to 23 when the root conditions shim generator retired into the condition
     * command's producer and glue renderer, then 23 to 22 when call-site convergence deleted the
     * entity conditions generator (the WHERE family's second and last model-taking emitter),
     * then 22 to 21 when the projection command retired the type-class generator, then 21 to
     * 20 when the type-unit relation's input-record rows retired the input-record generator's
     * whole-population entry point (the per-row build method takes a type, not the model), then
     * 20 to 18 when the fetchers kind folded (the error-type and connection fetcher generators'
     * loops became per-row builds). The schema-shape fold held this at 18 by exchange: the
     * schema-class assembler's rows-taking canonical entry arrived (it legitimately keeps the
     * model for the TypeResolver, error-fetcher and scalar registration reads) and an unused
     * set-taking convenience overload left; the per-type emitters' whole-population entry
     * points became test conveniences that derive their rows through the producer.
     * <p>18 to 9 when those test conveniences left the emitters. A convenience that derives its
     * rows through the producer is still an emitter calling a planner, and the label made it look
     * like scaffolding rather than a layering choice: an emitter executes commands and the
     * generator is what calls planners in order and hands the results over. The seven of them,
     * five schema-shape entry points and the fetchers one that orchestrated four producers at
     * once, are {@code SchemaShapeRenderTestSupport} and {@code TypeFetcherRenderTestSupport} in
     * the test sources now, where a fixture may hold both ends. One breach is left and is not in
     * this count's shape: {@code TypeFetcherGenerator} builds a launcher relation mid-emit for
     * nesting-reached types, which is the plan carrying too little rather than a call in the wrong
     * place, and it has its own item.
     *
     * <p>9 to 7 when the node id encoder came to read its nodes from the store and the
     * {@code Query.node} fetcher stopped reading the model for whether any node exists; 7 to 6 when the
     * entity dispatch came to render from the store's entities; 6 to 5 when the dispatch tables came
     * to be emitted from the store's handler entries.
     */
    private static final int MODEL_TAKING_ENTRY_POINTS = 5;

    /**
     * {@code instanceof} sites in {@code generators/} naming a leaf of the seven hierarchies.
     * Lowered 104 to 100 with the conditions shim generator's retirement, then 100 to 97 with
     * call-site convergence (the entity generator's participant dispatch and the inline hosts'
     * filter plumbing), then 97 to 83 when the projection command relocated the type-class
     * generator's and the four inline arm emitters' dispatch into the projection producer, then
     * 83 to 81 when the discriminated-interface assembly's residence-split reads moved into the
     * schema's joined-table reprojection fold, then 81 to 72 when the fetchers kind folded (the
     * two-pass membership loops' variant filters and the seen-seed moved into the type-unit
     * producer, and the nesting-reach recursion into the schema's reach fold), then 72 to 71
     * when the schema-shape kind folded (the enum generator's membership probe moved into the
     * type-unit producer's total form switch; the registrations emitter's dispatch count is
     * unchanged, its hosting filter having become per-row routing), then 71 to 69 when the
     * lookup triplet dissolved (the reified-read arm's lookup twin deleted outright; the
     * list-scatter gate's two-leaf disjunction became one leaf read forking on the
     * {@code LookupResolution}). Raised 69 to 71 when the discriminated interface child gained
     * its batched half: two emission gates read the new leaf by identity (the list-scatter
     * helper gate and the orderBy-helper gate), neither census-enforced, both discoverable at
     * the compile tier because a rows method calling an unemitted helper does not compile.
     * Raised 71 to 72 when that leaf's connection cardinality lifted: the connection-scatter
     * helper gate gained the same leaf read its list sibling already had, discoverable at the
     * compile tier for the same reason. Lowered 72 to 69 when the render-side form resolution
     * folded: the object generator's six-leaf {@code instanceof} chain over the form-carrying arms
     * (three of them naming a leaf this scan counts) became one read of
     * {@link no.sikt.graphitron.rewrite.model.CarriesObjectForm}, which the arms opt into, so the
     * arm list is declared on the variants instead of restated at each consumer. Lowered 69 to
     * 68 when the tenant-routing emitter's by-name resolution stopped probing the flat field
     * index for an {@code OutputField} and read the coordinate's tenant binding instead, the one
     * lookup that serves nested coordinates too. Lowered 68 to 66 when the INSERT emitters folded
     * onto one paired column/cell walk over the INSERT column plan: the bulk lambda-shape probe that
     * tested each leaf for a NodeId carrier retired with the stream lambda it chose between.
     * Raised 66 to 67 when the same-row table child landed: its fetcher read in
     * {@code FetcherEmitter.bindRaw}, a new leaf's one read site rather than new dispatch on an
     * existing leaf. Lowered 67 to 64 when an errors field became an outcome's alone: the three
     * probes that read an {@code ErrorsField}'s transport went with the transport. Lowered 64 to
     * 63 when the same-row table child retired, its fetcher read in {@code bindRaw} with it.
     * Lowered 63 to 61 when {@code @sourceRow} was removed: the lifter arms of the record-parent
     * key extraction and the child service's key source went with it. Raised 61 to 62 when the
     * shared {@code PageInfo} was wired: the registrations emitter's arm for the page-info leaf,
     * the smallest repair of a field left to graphql-java's default fetcher; it moves to the
     * store-reading connection emitter when the connection classes are generated. Raised 62 to 64
     * when the facets types were wired to their generated records: the registrations emitter's arm
     * for the facets and facet value leaves, leaving with the connection units the same way.
     * Lowered 64 to 62 when the connection classes came to be rendered from the store: the
     * registrations emitter's connection and edge arms went, the store-rendered class registering
     * those fields itself. Lowered 62 to 60 when every service fetcher came to be emitted from the
     * store: the type fetcher generator's and the registrations emitter's unclassified-field filters
     * went, a field the store owns being kept whatever the walk made of it.
     * Lowered 58 to 57 when a DELETE came to be emitted from the store: the id-from-RETURNING child
     * leaf went, taking its fetcher dispatch site with it.
     * Lowered 57 to 50 when which types get a schema class came to be read from the store: the
     * registrations emitter's choice of body became a switch, its arms counted by the pin below.
     * Lowered 50 to 49 when a child looked up by keys came to be loaded by the store: the type
     * fetcher generator's input-rows dispatch on the walk's lookup source went.
     * Lowered 49 to 48 when an {@code @error} type's fields came to be read from the store: the schema
     * class generator's filter on the classified type went.
     * Lowered 48 to 29 when every field read off what its parent holds came to be read from the store:
     * the fetcher emitter's and the registrations emitter's record-read arms went. Lowered 29 to 20
     * when every batched child came to be loaded by the store: the fetcher generator's order-helper
     * and scatter-helper gates over the batched children and the key-extraction and loader helpers
     * behind them went. Lowered 20 to 18 when the walk's root read arm went: the fetcher generator's
     * order-helper gates over the root table reads went with it.
     */
    private static final int GENERATOR_LEAF_INSTANCEOF_SITES = 18;

    /**
     * {@code case} patterns in {@code generators/} naming a leaf of the seven hierarchies.
     * Lowered 89 to 87 with call-site convergence (the retired entity conditions generator's
     * participant dispatch), then 87 to 78 when the projection command relocated the retired
     * type-class generator's selection switch, then 78 to 77 when the input-record fold's
     * reach walk moved into the schema's argument-reachability fold (its InputType case went
     * with it, to `rewrite/`, outside both scans), then 77 to 75 when the fetchers kind folded
     * (the retired pivot-wiring helpers' PivotField/BatchedPivotField cases moved into the
     * reach fold with the same relocation), then 75 to 74 when the schema-shape kind folded
     * (the input generator's InputType membership case moved into the type-unit producer's
     * total form switch), then 74 to 76 when the polymorphic delivery split doubled the child
     * leaf pair (the fetcher dispatch gained the two batched arms; the parent-input rows-method
     * gate swapped its two wrapper-derived arms for two identity reads), then 76 to 69 when
     * the lookup triplet dissolved (the two dedicated fetcher arms merged into their siblings
     * behind the launcher row's source-arm fork, the deleted input-rows adapter's three-arm
     * name switch went with its file, and the parent-input rows-method gate's lookup twin
     * collapsed onto the sibling arm). Lowered 69 to 62 when the DML verb split dissolved:
     * the dispatch block's four verb arms merged into one direct-return arm forking on the
     * carried write arm, and its four payload-carrier arms folded onto the two record-carrier
     * arms (the per-verb emit bodies survive behind write-arm switches the pattern does not
     * count, because the fork is member payload, not leaf identity). Lowered 62 to 60 when the
     * pivot payload single-homed: the registrations emitter's two pivot-leaf spec arms became
     * one read of the {@code PivotSpecField} seal, which the pattern does not count for the
     * same reason it skips the write-arm switches (a seal read is payload access, not leaf
     * identity; the generator sites spell it with the nested-type import). Lowered 60 to 59
     * when the routine root folded onto the table read's source axis: the dedicated dispatch
     * arm deleted, the surviving arm's row fork living in the launcher row's source arm.
     * Raised 59 to 60 when the routine carrier landed (the fetcher dispatch gained the
     * {@code MutationRoutineWriteRecordField} arm, a new leaf's one dispatch site, not new
     * dispatch on an existing leaf). Raised 60 to 62 when the discriminated interface child's
     * batched half landed: the fetcher dispatch arm plus the parent-input key-wrap probe's arm,
     * both a new leaf's own sites rather than new dispatch on an existing leaf. Lowered 62 to 61
     * when the errors field's localContext transport retired, taking its transport arm with it.
     * Lowered 61 to 57 when the INSERT emitters folded onto one paired column/cell walk over the
     * INSERT column plan: the column-list and cell-list switches over the two column carriers
     * retired, the plan already naming each column and whether its writer decodes.
     * Raised 57 to 58 when the same-row table child landed: its no-method arm in the fetcher
     * dispatch, a new leaf's one dispatch site. Lowered 58 to 56 when an errors field became an
     * outcome's alone: the switch over its two transports went with the transport. Lowered 56 to
     * 55 when the same-row table child retired, taking its no-method arm with it. Lowered 55 to
     * 45 when the walk's service leaves were deleted: the fetcher dispatch's ten service arms
     * went with them, the store emitting every {@code @service} field. Lowered 43 to 42 when a
     * DELETE came to be emitted from the store: the id-from-RETURNING child leaf's fetcher arm went
     * with the leaf. Raised 42 to 51 when which types get a schema class came to be read from the
     * store: the registrations emitter's seven {@code instanceof} sites became arms here, and with
     * them the connection and edge arms of the schema-shape planner, deleted for 27 references of
     * the pin below. They leave as each kind's registrations are rendered from the store.
     * Lowered 51 to 49 when the facets and facet value types' registrations came to be rendered beside
     * their records, from the store: the arms of the two kinds went.
     * Lowered 49 to 42 when the walk's DML path was deleted: the direct-return DML leaf's and the
     * two DML record carriers' fetcher, edge, tenant and parent-source arms went with the leaves.
     * Lowered 42 to 40 when the store took the child connections over participants on tables of
     * their own: the batched interface and union leaves' row-keyed parent-input arms went.
     * Lowered 40 to 38 when the store took the roots over participants on tables of their own whole:
     * the root interface and union leaves' render arms went.
     * Lowered 38 to 34 (2026-12-30) when the store took the children over participants on tables of
     * their own whole: the four child interface and union leaves' fetcher dispatch arms went.
     * Lowered 34 to 33 (2026-12-31) when the store took the @splitQuery @pivot: the batched pivot
     * leaf's row-keyed parent-input arm went.
     * Lowered 33 to 31 when every field read off what its parent holds came to be read from the store:
     * the record-read leaves' two fetcher dispatch arms went.
     * Lowered 31 to 29 when every batched child came to be loaded by the store: the two batched
     * leaves' row-keyed parent-input arms went.
     */
    private static final int GENERATOR_LEAF_CASE_PATTERNS = 29;

    /**
     * Leaf references ({@code instanceof} plus {@code case}) inside {@code plan/}: the relocation
     * guard. Rises as families migrate their dispatch into producers, ratchets to zero when the
     * fact walk replaces it. Update deliberately per slice, in either direction. Opened at 1 (the
     * node-fetcher membership gate in {@link no.sikt.graphitron.plan.EmitPlan#produce} reads a
     * {@link no.sikt.graphitron.rewrite.model.GraphitronType} leaf); raised to 10 when the
     * condition command's producer ({@link no.sikt.graphitron.plan.ConditionCommands}) relocated
     * the WHERE family's coordinate dispatch out of the retired shim generator; lowered to 6 when
     * that producer's membership collapsed onto the
     * {@link no.sikt.graphitron.rewrite.model.SqlGeneratingField} capability read (identity arms
     * remain only for the participant-bearing roots, the nesting recursion, and the two
     * emit-gap backstops); raised to 42 when the projection command's producer
     * ({@link no.sikt.graphitron.plan.ProjectionCommands}) relocated the projection family's
     * exhaustive leaf dispatch, the required-projection walk and its containment check out of
     * {@code generators/} — the four-layer window the tertiary count exists to make visible,
     * ratcheting back down when the fact walk replaces the relocated dispatch; lowered to 38
     * when the correlation keys became gated contribution arms and the walk and check they
     * replaced (with their capability {@code instanceof} probes) were deleted; raised to 56 when
     * the launcher command's producer ({@link no.sikt.graphitron.plan.LauncherCommands})
     * relocated the root family's covered-family fact (a total switch over
     * {@link no.sikt.graphitron.rewrite.model.QueryField}'s twelve permits) and its migration
     * dial out of the fetcher generator's dispatch, which now routes on row presence; raised to
     * 67 when the routine root migrated and the dial classification became a second total
     * switch over the permits (exhaustiveness in exchange for the default throw), with the row
     * production fork joining it; raised to 69 when the interface root migrated (its arm in the
     * production fork plus the schema-free assembly's membership read). The residence-split
     * dispatch itself did not land here: it reads <em>classified fields</em>, an ancestor-free
     * post-walk fact, so it folded into the schema's joined-table reprojection index beside the
     * other post-walk folds rather than into a producer. Lowered to 55 when the lookup root's
     * fold closed the migration: the covered-family census and the dial classification (two
     * dozen restated permits) collapsed into the one membership-and-production switch
     * ({@link no.sikt.graphitron.plan.LauncherCommands}), whose totality with no default is the
     * membership enforcer. Raised to 61 when the type-unit producer
     * ({@link no.sikt.graphitron.plan.FetchersPlanner}) relocated the fetchers kind's variant
     * membership (the four hosting classifications, the error and connection arms) out of the
     * retired two-pass loops. Raised to 85 when the schema-shape kind joined it: the total form
     * switch over the classification's eighteen leaf permits (including the two deliberate
     * no-row verdicts) plus the registersFetchers rule's six identity reads, replacing the
     * fifth and last membership copy (the schema-class assembler's own enumeration). Raised to
     * 87 when the polymorphic delivery split doubled the child leaf pair (the projection
     * producer's contribution switch gained the two batched leaves' correlation-key arms).
     * Raised to 91 when the DML reentry fold landed the launcher producer's per-family
     * membership switches and the validator's launcher-method census mirror (the mirror's
     * root-kind case labels; the child and DML arms reference their leaves fully qualified,
     * which this counting rule deliberately does not chase). Raised to 145 when the recompile
     * graph became a projection: the fetcher edge relation's producer
     * ({@link no.sikt.graphitron.plan.FetcherEdgeCommands}) landed three total
     * membership-and-production switches (query, mutation and child families) so the
     * non-launcher fetcher references are plan data, and the model-sourced graph builder's
     * unpriced switch tree in {@code compile/} deleted; the edges were always computed at
     * produce time, only the re-derivation died. Lowered to 144 when connection synthesis
     * became a coordinate-keyed relation and the facet lookup
     * ({@link no.sikt.graphitron.plan.ConditionCommands}) cut over from a
     * name-recomputing registry probe (an {@code instanceof} on the ConnectionType leaf) to the
     * relation's typed accessor on {@link no.sikt.graphitron.rewrite.GraphitronSchema#connectionSynthesis()}.
     * Raised to 156 when the launcher producer declared its minting membership as data
     * (a leaf-keyed minting-kind set with the {@code covers} accessor's DML-leaf probe), and
     * {@code mintedMethodOf} plus the schema-free walk re-sourced onto it: the two consumers'
     * arms then named their leaves in import-short form this counting rule chases, where the
     * previous fully-qualified spellings sat outside it; same dispatch, then visible to the
     * count. Lowered to 140 when back-half membership re-sourced onto the operation members
     * and the delivery fact: the launcher's leaf-identity membership arms (the root family's
     * null arms, the census naming switch, the schema-free filter's leaf probe) retired for
     * the member-derived launch verdict
     * ({@link no.sikt.graphitron.plan.LauncherCommands.Launch}), the condition producer's
     * polymorphic-root arms dissolved into the condition member's sealed participant arm, and
     * the projection producer's six table-target leaf arms merged into one
     * {@code TableTargetField} arm whose forks read members and delivery; the surviving
     * references are payload dispatch behind verdict guards plus the sealed nest, pivot and
     * record arms, each named for a dissolution slice. Lowered to 132 when the lookup triplet
     * dissolved: the edge producer's three vacuous lookup arms deleted, the launcher's four
     * lookup payload arms folded into their sibling arms behind the lookup-member fork, and
     * the projection's inline-correlation lookup read collapsed onto the surviving inline
     * leaf. Lowered 132 to 128 when the DML verb split dissolved: the edge producer's four
     * payload-verb arms folded onto the direct-return and record-carrier arms, all of which
     * keep the condition-glue derivation. Lowered 128 to 124 when the routine root and the
     * pivot payload folded: the launcher's two routine dispatch arms merged into the root
     * table read's source-axis fork, the edge producer's routine null arm went with the leaf,
     * and the projection's address census folded its two pivot arms onto the
     * {@code PivotSpecField} seal (which this counting rule still chases in plan/, so the
     * fold is one reference where two stood). Raised 124 to 125 when the routine carrier
     * landed (the fetcher edge producer's mutation switch gained the new leaf's
     * condition-glue arm). Raised 125 to 128 when the discriminated interface child's batched
     * half landed: the launcher's batched-child payload arm on both walks, plus the fetcher edge
     * producer's null arm (its participant projections being edges of the launcher row's
     * discriminated source instead). Raised 128 to 139 when the routine-write relation landed:
     * one producer's total mutation switch, nine arms of which two mint a row and seven are
     * non-members by the fact, plus its two walks' {@code MutationField} narrowings. The nine are
     * the price of membership living in one place: a new mutation leaf fails to compile here
     * rather than silently emitting nothing, which is the same trade the fetcher edge producer's
     * switch makes. Raised 139 to 140 when the key-projection relation landed: the producer narrowed
     * the type a store-resolved projection names to {@code NodeType} in order to read the decode
     * helper and key list off it. Lowered 140 to 139 when that producer stopped reading the walk
     * at all: the narrowing existed only because the projection's table, key list and decode
     * reference were fetched off {@code GraphitronSchema}, and those are captured facts, so they
     * moved to the reader that assembles them out of the catalog and intent relations. The producer
     * is a shape transform now, with no leaf to name and no second resolution to disagree with.
     * This is the direction the tertiary pin exists to record: a relocation that reached the store
     * rather than one still fed by leaf dispatch. Lowered 139 to 138 when the {@code @error}
     * fetchers membership stopped filtering {@code schema.types()} on the {@code ErrorType} leaf:
     * "which types are {@code @error} types" is a model question with two askers (this producer
     * and the {@code ErrorMappings} emitter's per-type dispatch-table mint), so it became one fold
     * on {@code GraphitronSchema} and neither asker names the leaf any more.
     * Raised 138 to 147 when the shared-alias agreement census landed on the projection producer:
     * nine references, and each earns its place. Four are the census's projection-identity switch,
     * one arm per result-key-aliasing family, which is what makes "these two same-named
     * projections are the same projection" an explicit per-family statement rather than an
     * implicit record comparison, and what makes a new alias-minting family fail loudly instead of
     * being censused by a formula nobody wrote for it. Two narrow the schema's field view to a
     * child field, two find the participants' spliced nesting subtrees (a nesting field is the
     * only splice, and a splice is how a non-participant type's bare alias reaches the fold), and
     * one selects the discriminated interfaces the census runs over, the same narrowing the
     * joined-table reprojection drain already makes.
     *
     * <p>Lowered 147 to 136 when the routine-write producer stopped walking: its membership switch
     * over the mutation hierarchy (nine arms, two of them minting a row and seven declaring the
     * shapes that do not) and the two narrowings that reached it are gone, the store-side admission stating
     * membership instead. What stayed is the error-channel read, and it costs this pin nothing
     * because it narrows to {@code MutationField}, a root of the classified model rather than a
     * leaf of any of the seven hierarchies. That is the shape a conversion
     * should leave behind: a producer that still asks the schema something asks it of the widest
     * carrier that can answer.
     *
     * <p>Raised 136 to 140 when the root {@code @service} table return gained its reentry
     * companion row: the launch family's payload dispatch reads the two service-table leaves
     * (two arms in the schema walk, two in the schema-free one), the same sanctioned payload-half
     * reads every other family's dispatch holds.
     *
     * <p>Raised 140 to 143 when the same-row table child landed: its contribution arm and its
     * projection-identity arm in the projection producer, and its no-row arm in the fetcher-edge
     * membership switch, each a new leaf's own exhaustive-switch site.
     *
     * <p>Lowered 143 to 140 when the same-row table child retired, taking those three arms.
     *
     * <p>Raised 140 to 141 when the shared {@code PageInfo} was wired: the schema-shape planner's
     * page-info arm, which registers where the type declares a specification field; it leaves with
     * the connection units when the connection classes are generated from the store.
     *
     * <p>Raised 141 to 143 when the facets types were wired: the schema-shape planner's arm for the
     * facets and facet value leaves, which register always; the facets row's producer reads the
     * same leaves. Both have left: the facets records and their registrations are written from the store.
     *
     * <p>Lowered 143 to 142 when the connection classes came to be rendered from the store: the
     * fetchers planner's connection-pair arm went with the per-type connection fetchers.
     *
     * <p>Lowered 142 to 123 when the walk's service leaves were deleted: the fetcher edge
     * producer's ten service arms, the launcher producer's eight service payload arms (the two
     * dispatch switches and the schema-free walk's four) and the projection producer's
     * correlation-key arm for the record child went with them.
     *
     * <p>Lowered 123 to 121 when a DELETE came to be emitted from the store: the projection and
     * fetcher edge producers' arms for the id-from-RETURNING child leaf went with the leaf.
     *
     * <p>Lowered 121 to 94 when which types get a schema class came to be read from the store: the
     * schema-shape planner went, with its arm for each kind of type.
     *
     * <p>Lowered 94 to 93 when whether the node fetcher is planned came to be read from the store.
     *
     * <p>Lowered 93 to 89 when the walk's DML path was deleted: the launcher's DML reentry
     * dispatch and the fetcher edge producer's DML arms went with the leaves.
     *
     * <p>Lowered 89 to 88 when a filter on the single child under a discriminated interface came to
     * be folded by its load: the condition producer's refusal of that leaf went.
     * Lowered 88 to 86 when the store took the roots over participants on tables of their own whole:
     * the fetcher edge producer's root interface and union arms went.
     * Lowered 86 to 78 (2026-12-30) when the store took the children over participants on tables of
     * their own whole: the fetcher edge and projection producers' arms for the four child interface
     * and union leaves went.
     * Lowered 78 to 59 when the store came to render every projection unit: the projection
     * producer's per-leaf arms went, and the launcher's cross-table terms with them.
     * Lowered 59 to 57 (2026-12-31) when the store took the @splitQuery @pivot: the launcher's two
     * batched pivot arms went.
     * Lowered 57 to 55 when the same reads came from the store: the fetcher edge producer's two
     * record-read arms went. Lowered 55 to 51 when every batched child came to be loaded by the
     * store: the launcher producers' batched arms went. Lowered 51 to 45 when the walk's root read arm
     * went: the launcher producer's root arms and its method census went.
     */
    private static final int PLAN_LEAF_REFERENCES = 45;

    /**
     * The seven sealed hierarchies whose leaf names count as emit dispatch. This is the wide
     * definition (all seven, {@code instanceof} and {@code case} counted separately); the
     * narrower three-field-hierarchy figure that has circulated is a different number under a
     * different rule and must not be swapped in here.
     */
    private static final String LEAF_HIERARCHIES =
        "(?:ChildField|QueryField|MutationField|InputField|OutputField|GraphitronType|GraphitronField)";

    private static final Pattern ENTRY_POINT =
        Pattern.compile("static\\s+[\\w<>,.\\[\\]\\s?]+?\\s+generate\\([^)]*GraphitronSchema");

    private static final Pattern LEAF_INSTANCEOF =
        Pattern.compile("instanceof " + LEAF_HIERARCHIES + "[.A-Za-z]*");

    private static final Pattern LEAF_CASE =
        Pattern.compile("case " + LEAF_HIERARCHIES + "[.A-Za-z]*");

    private static Path mainSourceRoot() {
        return GuardScope.locateRepoRoot().resolve("graphitron/src/main/java/no/sikt/graphitron");
    }

    @Test
    void modelTakingEntryPointsInGenerators() throws IOException {
        int count = countMatches(mainSourceRoot().resolve("rewrite/generators"), ENTRY_POINT);
        assertThat(count)
            .as("generate(...GraphitronSchema...) entry points under generators/; a rise is a new "
                + "model-holding emitter (add a producer instead), a drop means lowering the pin "
                + "in the same commit")
            .isEqualTo(MODEL_TAKING_ENTRY_POINTS);
    }

    @Test
    void leafDispatchSitesInGenerators() throws IOException {
        Path generators = mainSourceRoot().resolve("rewrite/generators");
        assertThat(countMatches(generators, LEAF_INSTANCEOF))
            .as("instanceof sites in generators/ naming a leaf of the seven hierarchies; a rise "
                + "is new emit dispatch on leaf identity, a drop means lowering the pin in the "
                + "same commit")
            .isEqualTo(GENERATOR_LEAF_INSTANCEOF_SITES);
        assertThat(countMatches(generators, LEAF_CASE))
            .as("case patterns in generators/ naming a leaf of the seven hierarchies; same rule "
                + "as the instanceof pin")
            .isEqualTo(GENERATOR_LEAF_CASE_PATTERNS);
    }

    @Test
    void leafReferencesInPlan() throws IOException {
        Path plan = mainSourceRoot().resolve("plan");
        int count = countMatches(plan, LEAF_INSTANCEOF) + countMatches(plan, LEAF_CASE);
        assertThat(count)
            .as("leaf references (instanceof + case) inside plan/: producers may hold relocated "
                + "leaf dispatch while it awaits the fact walk, and every move of this number is "
                + "a deliberate pin update, not drift")
            .isEqualTo(PLAN_LEAF_REFERENCES);
    }

    /** Line-based occurrence count over every {@code .java} file under {@code root}. */
    private static int countMatches(Path root, Pattern pattern) throws IOException {
        if (!Files.isDirectory(root)) {
            return 0;
        }
        int count = 0;
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                for (String line : Files.readAllLines(file)) {
                    var matcher = pattern.matcher(line);
                    while (matcher.find()) {
                        count++;
                    }
                }
            }
        }
        return count;
    }
}
