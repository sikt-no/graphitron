package no.sikt.graphitron.model.diagnostics;

import graphql.language.SourceLocation;
import no.sikt.graphitron.model.test.FactGraphs;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static no.sikt.graphitron.model.Tables.DIAGNOSTIC;
import static no.sikt.graphitron.model.Tables.REJECTION_VALIDATION_ERROR;
import static no.sikt.graphitron.model.test.FactWriters.rejectionFacts;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Meta-test asserting that every {@link Rejection} sealed permit reachable from a
 * {@link ValidationError} survives the trip a finding takes into the store: written to the rejection
 * residue by the build's loader and read back from the {@code diagnostic} view as one row carrying a
 * severity and the permit's own code, which is what the editor replays. The residue loader's
 * exhaustive {@code switch} already makes "missing permit" a compile error; this pins that no permit
 * is lost or doubled on its way to the view, and
 * surfaces a permit that is as a targeted failure rather than a generic NPE.
 *
 * <p>The residue writer is the subject, so each case writes into a graph of its own in a store lent
 * from the pool and reads only that graph back.
 */
class RejectionResidueCoverageTest {

    @RegisterExtension
    static final FactGraphs.Reader FACTS = FactGraphs.reader();

    @Test
    void everyRejectionPermitReplaysWithASeverity() {
        var permits = collectLeafPermits(Rejection.class);
        assertThat(permits)
            .as("Rejection sealed hierarchy must have at least one leaf")
            .isNotEmpty();

        var loc = new SourceLocation(1, 1, "/tmp/coverage.graphqls");

        var unmapped = new ArrayList<String>();
        FACTS.lend(null, List.of(), lent -> {
            DSLContext dsl = lent.dsl();
            String graph = lent.graphName();
            var facts = rejectionFacts(dsl, graph, lent.directory());
            for (var permit : permits) {
                var sample = sampleFor(permit);
                if (sample == null) {
                    unmapped.add(permit.getName() + " (no test sample)");
                    continue;
                }
                List<DiagnosticRow> diags;
                try {
                    facts.write(List.of(new ValidationError("Coord", sample, loc)));
                    diags = replay(dsl, graph);
                } catch (RuntimeException e) {
                    unmapped.add(permit.getName() + " (replay threw: " + e + ")");
                    continue;
                }
                if (diags.size() != 1 || diags.get(0).severity() == null) {
                    unmapped.add(permit.getName() + " (unmapped severity)");
                }
            }
            return null;
        });
        assertThat(unmapped)
            .as("every Rejection permit must replay as one diagnostic carrying a severity")
            .isEmpty();
    }

    /** One row of the {@code diagnostic} view: what the editor replays as a squiggle. */
    private record DiagnosticRow(String severity, String lspCode) {}

    /** The {@code diagnostic} view's rows for this case's graph. */
    private static List<DiagnosticRow> replay(DSLContext dsl, String graph) {
        return dsl.select(DIAGNOSTIC.SEVERITY, DIAGNOSTIC.LSP_CODE)
            .from(DIAGNOSTIC)
            .where(DIAGNOSTIC.GRAPH_NAME.eq(graph))
            .fetch(r -> new DiagnosticRow(r.value1(), r.value2()));
    }

    /**
     * The membership binding for the {@code lspCode()} sub-seals: every leaf that declares a code
     * carries it to the wire, and every codeless leaf arrives codeless. Membership is read off the
     * leaf itself (does it expose a public no-arg {@code lspCode()}?), so a leaf <em>gaining</em> a
     * code the residue loader's match list does not know fails here rather than passing silently,
     * which its exhaustive switch alone cannot catch. One decode site now: the loader writes
     * {@code lsp_code} and the editor reads the column, where the code used to be matched a second
     * time on the way to the diagnostic.
     */
    @Test
    void everyDeclaredLspCodeReachesTheWire() {
        var permits = collectLeafPermits(Rejection.class);
        var loc = new SourceLocation(1, 1, "/tmp/coverage.graphqls");

        var samples = new ArrayList<Rejection>();
        for (var permit : permits) {
            var sample = sampleFor(permit);
            assertThat(sample).as("no test sample for %s", permit.getName()).isNotNull();
            samples.add(sample);
        }
        assertThat(samples.stream().anyMatch(s -> declaredLspCode(s) != null))
            .as("the hierarchy declares codes, so this pins something")
            .isTrue();

        FACTS.lend(null, List.of(), lent -> {
            DSLContext dsl = lent.dsl();
            String graph = lent.graphName();
            var facts = rejectionFacts(dsl, graph, lent.directory());
            for (var sample : samples) {
                String declared = declaredLspCode(sample);
                facts.write(List.of(new ValidationError("Coord", sample, loc)));

                var storeCode = dsl
                    .selectFrom(REJECTION_VALIDATION_ERROR)
                    .where(REJECTION_VALIDATION_ERROR.GRAPH_NAME.eq(graph))
                    .fetchOne(r -> Optional.ofNullable(r.getLspCode()));
                assertThat(storeCode).isNotNull();
                assertThat(storeCode.orElse(null))
                    .as("the residue lsp_code for %s", sample.getClass().getName())
                    .isEqualTo(declared);

                var diags = replay(dsl, graph);
                String onTheWire = diags.size() == 1 ? diags.get(0).lspCode() : null;
                assertThat(onTheWire)
                    .as("the view lsp_code for %s", sample.getClass().getName())
                    .isEqualTo(declared);
            }
            return null;
        });
    }

    /** The leaf's own declaration: its public no-arg {@code lspCode()}, or null where none. */
    private static String declaredLspCode(Rejection sample) {
        try {
            return (String) sample.getClass().getMethod("lspCode").invoke(sample);
        } catch (NoSuchMethodException e) {
            return null;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("lspCode() on " + sample.getClass().getName() + " failed", e);
        }
    }

    private static Set<Class<?>> collectLeafPermits(Class<?> root) {
        var leaves = new LinkedHashSet<Class<?>>();
        walk(root, leaves);
        return leaves;
    }

    private static void walk(Class<?> node, Set<Class<?>> out) {
        var permits = node.getPermittedSubclasses();
        if (permits == null || permits.length == 0) {
            if (Rejection.class.isAssignableFrom(node)) {
                out.add(node);
            }
            return;
        }
        for (var p : permits) {
            walk(p, out);
        }
    }

    /**
     * Returns a representative {@link Rejection} instance for each leaf permit class. Kept here
     * (rather than in {@link Rejection} itself) so adding a permit forces an obvious test failure
     * and a deliberate edit at this site: the test author has to look at the new permit and
     * decide what severity and code it should carry.
     */
    private static Rejection sampleFor(Class<?> permit) {
        if (permit == Rejection.AuthorError.Structural.class) {
            return new Rejection.AuthorError.Structural("reason");
        }
        if (permit == Rejection.AuthorError.UnknownName.class) {
            return new Rejection.AuthorError.UnknownName(
                "summary", Rejection.AttemptKind.COLUMN, "attempt", List.of("candidate"));
        }
        if (permit == Rejection.AuthorError.AccessorMismatch.class) {
            return new Rejection.AuthorError.AccessorMismatch("reason");
        }
        if (permit == Rejection.AuthorError.RecordBindingMultiProducer.class) {
            return new Rejection.AuthorError.RecordBindingMultiProducer(
                "FilmDetails",
                List.of(new Rejection.AuthorError.RecordBindingMultiProducer.Binding(
                    "@service on Query.filmDetails via com.example.FilmService.getFilm",
                    String.class.getName())));
        }
        if (permit == Rejection.AuthorError.MultiProducerDomainTypeDisagreement.class) {
            // Cross-producer source-type disagreement. Two participants on the same SDL payload
            // type with disagreeing claims is the minimum shape that exercises the multi-arm
            // message rendering; the claims are spelled as the arms state themselves, which is
            // what the participant carries.
            return new Rejection.AuthorError.MultiProducerDomainTypeDisagreement(
                "FilmListPayload",
                List.of(
                    new Rejection.AuthorError.MultiProducerDomainTypeDisagreement.Participant(
                        "Mutation", "createFilms", "Record(film)"),
                    new Rejection.AuthorError.MultiProducerDomainTypeDisagreement.Participant(
                        "Mutation", "runFilms", "TableRecord(FilmRecord)")));
        }
        if (permit == Rejection.AuthorError.SortEnumMissingOrder.class) {
            // An @orderBy sort enum carrying values with no ordering directive. Two missing
            // values exercise the accumulate-all multi-line message shape; the residue loader's
            // switch on Rejection.AuthorError catches it uniformly (Error severity).
            return new Rejection.AuthorError.SortEnumMissingOrder(
                "ActorOrderField", List.of("LAST_NAME", "LAST_UPDATE"));
        }
        if (permit == Rejection.AuthorError.TenantColumnTypeDisagreement.class) {
            // Tenant-scope classification rejection: the configured tenant column resolves to
            // disagreeing Java types across catalog tables. Two sites exercise the multi-line
            // message shape; the residue loader's switch on Rejection.AuthorError catches it
            // uniformly (Error severity).
            return new Rejection.AuthorError.TenantColumnTypeDisagreement(
                "eier_organisasjon",
                List.of(
                    new Rejection.AuthorError.TenantColumnTypeDisagreement.TableSite(
                        "public.emne",
                        Integer.class.getName(),
                        Integer.class.getName()),
                    new Rejection.AuthorError.TenantColumnTypeDisagreement.TableSite(
                        "public.person",
                        String.class.getName(),
                        String.class.getName())));
        }
        if (permit == Rejection.AuthorError.NoTenantBinding.class) {
            // Tenant-binding fold rejection: a field reaches a tenant-scoped table with no
            // binding in scope. the residue loader's switch on Rejection.AuthorError catches
            // it uniformly (Error severity).
            return new Rejection.AuthorError.NoTenantBinding(
                "Query.emner", "emne",
                "no argument or input field maps to tenant column 'eier_organisasjon', and no"
                    + " ancestor established a tenant context.");
        }
        if (permit == Rejection.InvalidSchema.Structural.class) {
            return new Rejection.InvalidSchema.Structural("reason");
        }
        if (permit == Rejection.InvalidSchema.DirectiveConflict.class) {
            return new Rejection.InvalidSchema.DirectiveConflict(List.of("a", "b"), "reason");
        }
        if (permit == Rejection.InvalidSchema.CaseFoldCollision.class) {
            return new Rejection.InvalidSchema.CaseFoldCollision(
                List.of("Foo", "foo"),
                Rejection.InvalidSchema.CaseFoldCollision.Origin.SDL,
                "");
        }
        if (permit == Rejection.Deferred.class) {
            return new Rejection.Deferred(
                "summary",
                new Rejection.StubKey.VariantClass(null));
        }
        // ReflectionError sub-seal of AuthorError (shared reflection-intrinsic arms). One
        // sample per arm; lspCodeOf forwards each arm's stable graphitron.reflect.* code.
        if (permit == no.sikt.graphitron.model.diagnostics.ReflectionError.ClassNotLoaded.class) {
            return new no.sikt.graphitron.model.diagnostics.ReflectionError.ClassNotLoaded("com.example.Missing");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.ReflectionError.ClassUnlinkable.class) {
            return new no.sikt.graphitron.model.diagnostics.ReflectionError.ClassUnlinkable("com.example.Mount",
                new no.sikt.graphitron.model.diagnostics.ReflectionError.ClassUnlinkable.Cause.SplitPackage(
                    "org.jooq.impl.ArrayRecordImpl", "org.jooq.impl"));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.ReflectionError.ReturnTypeMismatch.class) {
            return new no.sikt.graphitron.model.diagnostics.ReflectionError.ReturnTypeMismatch(
                "com.example.Svc", "getFilm", "FilmRecord", "String");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.ReflectionError.ParameterNamesMissing.class) {
            return new no.sikt.graphitron.model.diagnostics.ReflectionError.ParameterNamesMissing(
                "com.example.Svc", "getFilm");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.ReflectionError.AmbiguousMethod.class) {
            return new no.sikt.graphitron.model.diagnostics.ReflectionError.AmbiguousMethod(
                "com.example.Svc", "getFilm",
                List.of("getFilm(java.lang.String)", "getFilm(java.lang.String, int)"),
                new no.sikt.graphitron.model.diagnostics.ReflectionError.AmbiguousMethod
                    .Ambiguity.NameShared());
        }
        // UpdateRowsError sub-seal of AuthorError. One sample per arm; the residue loader's
        // switch on Rejection.AuthorError catches the whole sub-family uniformly (Error severity).
        if (permit == no.sikt.graphitron.model.diagnostics.UpdateRowsError.NoUniqueKeyCoverage.class) {
            return new no.sikt.graphitron.model.diagnostics.UpdateRowsError.NoUniqueKeyCoverage(
                "film",
                List.of(new no.sikt.graphitron.model.jooq.ColumnRef("title", "TITLE", "java.lang.String")),
                List.of(new no.sikt.graphitron.model.diagnostics.MatchedKey.PrimaryKey(
                    List.of(new no.sikt.graphitron.model.jooq.ColumnRef("film_id", "FILM_ID", "java.lang.Integer")),
                    "film_pkey")));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.UpdateRowsError.NoSetFields.class) {
            return new no.sikt.graphitron.model.diagnostics.UpdateRowsError.NoSetFields(
                "film",
                new no.sikt.graphitron.model.diagnostics.MatchedKey.PrimaryKey(
                    List.of(new no.sikt.graphitron.model.jooq.ColumnRef("film_id", "FILM_ID", "java.lang.Integer")),
                    "film_pkey"));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.UpdateRowsError.MixedCarrierKeyMembership.class) {
            // Models an own-columns carrier whose lifted columns straddle the matched key: the only
            // carrier shape that still reaches this arm. A self-FK reference routes wholly to SET,
            // and a cross-table FK reference partitions per column.
            return new no.sikt.graphitron.model.diagnostics.UpdateRowsError.MixedCarrierKeyMembership(
                "ownKey",
                List.of(new no.sikt.graphitron.model.jooq.ColumnRef("actor_id", "ACTOR_ID", "java.lang.Integer")),
                List.of(new no.sikt.graphitron.model.jooq.ColumnRef("last_update", "LAST_UPDATE", "java.time.LocalDateTime")));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.UpdateRowsError.NullableStraddlingReference.class) {
            // Models the nullable spelling of an admitted straddling cross-table FK reference.
            return new no.sikt.graphitron.model.diagnostics.UpdateRowsError.NullableStraddlingReference(
                "ref", new SourceLocation(1, 1), "film_actor",
                new no.sikt.graphitron.model.diagnostics.MatchedKey.PrimaryKey(
                    List.of(new no.sikt.graphitron.model.jooq.ColumnRef("actor_id", "ACTOR_ID", "java.lang.Integer"),
                        new no.sikt.graphitron.model.jooq.ColumnRef("film_id", "FILM_ID", "java.lang.Integer")),
                    "film_actor_pkey"),
                List.of(new no.sikt.graphitron.model.jooq.ColumnRef("actor_id", "ACTOR_ID", "java.lang.Integer")),
                List.of(new no.sikt.graphitron.model.jooq.ColumnRef("last_update", "LAST_UPDATE", "java.time.LocalDateTime")));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.UpdateRowsError.UnsupportedInputFieldShape.class) {
            return new no.sikt.graphitron.model.diagnostics.UpdateRowsError.UnsupportedInputFieldShape(
                "nested", "NestingField", "nested input types in @mutation(typeName: UPDATE) fields are not yet supported");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.UpdateRowsError.OverrideConditionNotSupported.class) {
            return new no.sikt.graphitron.model.diagnostics.UpdateRowsError.OverrideConditionNotSupported(
                "syntheticName", new SourceLocation(1, 1));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.UpdateRowsError.PlainColumnCollision.class) {
            return new no.sikt.graphitron.model.diagnostics.UpdateRowsError.PlainColumnCollision(
                "name", "alias", "name");
        }
        // DeleteRowsError sub-seal of AuthorError. One sample per arm; the residue loader's
        // switch on Rejection.AuthorError catches the whole sub-family uniformly (Error severity),
        // and lspCodeOf forwards each arm's stable graphitron.delete-rows.* code.
        if (permit == no.sikt.graphitron.model.diagnostics.DeleteRowsError.NoUniqueKeyCoverage.class) {
            return new no.sikt.graphitron.model.diagnostics.DeleteRowsError.NoUniqueKeyCoverage(
                "film",
                List.of(new no.sikt.graphitron.model.jooq.ColumnRef("title", "TITLE", "java.lang.String")),
                List.of(new no.sikt.graphitron.model.diagnostics.MatchedKey.PrimaryKey(
                    List.of(new no.sikt.graphitron.model.jooq.ColumnRef("film_id", "FILM_ID", "java.lang.Integer")),
                    "film_pkey")));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.DeleteRowsError.UnsupportedInputFieldShape.class) {
            return new no.sikt.graphitron.model.diagnostics.DeleteRowsError.UnsupportedInputFieldShape(
                "nested", "NestingField", "nested input types in @mutation(typeName: DELETE) fields are not yet supported");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.DeleteRowsError.OverrideConditionNotSupported.class) {
            return new no.sikt.graphitron.model.diagnostics.DeleteRowsError.OverrideConditionNotSupported(
                "syntheticName", new SourceLocation(1, 1));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.DeleteRowsError.IdempotentDeleteNeedsPrimaryKey.class) {
            return new no.sikt.graphitron.model.diagnostics.DeleteRowsError.IdempotentDeleteNeedsPrimaryKey(
                "film",
                List.of(new no.sikt.graphitron.model.jooq.ColumnRef("title", "TITLE", "java.lang.String")),
                List.of(new no.sikt.graphitron.model.jooq.ColumnRef("film_id", "FILM_ID", "java.lang.Integer")));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.DeleteRowsError.IdempotentDeleteEchoUnencodable.class) {
            return new no.sikt.graphitron.model.diagnostics.DeleteRowsError.IdempotentDeleteEchoUnencodable(
                "film_category", "FilmCategoryNode",
                List.of(new no.sikt.graphitron.model.jooq.ColumnRef("film_id", "FILM_ID", "java.lang.Integer"),
                    new no.sikt.graphitron.model.jooq.ColumnRef("category_id", "CATEGORY_ID", "java.lang.Integer")),
                List.of(new no.sikt.graphitron.model.jooq.ColumnRef("last_update", "LAST_UPDATE", "java.time.LocalDateTime")));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.DeleteRowsError.FailOnMissingNeedsKey.class) {
            return new no.sikt.graphitron.model.diagnostics.DeleteRowsError.FailOnMissingNeedsKey(
                "film",
                List.of(new no.sikt.graphitron.model.jooq.ColumnRef("release_year", "RELEASE_YEAR", "java.lang.Integer")));
        }
        // FailOnMissingError sub-seal of AuthorError. One sample per arm; the residue loader's
        // switch on Rejection.AuthorError catches the whole sub-family uniformly (Error severity), and
        // lspCodeOf forwards each arm's stable graphitron.fail-on-missing.* code.
        if (permit == no.sikt.graphitron.model.diagnostics.FailOnMissingError.UnsupportedVerb.class) {
            return new no.sikt.graphitron.model.diagnostics.FailOnMissingError.UnsupportedVerb(
                "UPDATE", List.of("DELETE"));
        }
        // ErrorChannelWalkerError sub-seal of AuthorError. One sample per arm; the residue loader's
        // switch on Rejection.AuthorError catches the whole sub-family uniformly (Error severity), and
        // lspCodeOf forwards each arm's stable graphitron.error-channel.* code.
        if (permit == no.sikt.graphitron.model.diagnostics.ErrorChannelWalkerError.NonNullableSuccessProjectionField.class) {
            return new no.sikt.graphitron.model.diagnostics.ErrorChannelWalkerError.NonNullableSuccessProjectionField(
                "FilmPayload", "film");
        }
        // WireCoercionError sub-seal of AuthorError. One sample per arm; the residue loader's
        // switch on Rejection.AuthorError catches them uniformly (Error severity), and lspCodeOf
        // forwards each arm's stable graphitron.wire-coercion.* code.
        if (permit == no.sikt.graphitron.model.diagnostics.WireCoercionError.Assignability.class) {
            return new no.sikt.graphitron.model.diagnostics.WireCoercionError.Assignability(
                "ID", "java.lang.String", "java.lang.Long", "@service argument 'id' of method 'getFilm'");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.WireCoercionError.EnumConstantDivergence.class) {
            return new no.sikt.graphitron.model.diagnostics.WireCoercionError.EnumConstantDivergence(
                "com.example.jooq.enums.MpaaRating", List.of("PG_13"), List.of("G", "PG", "R"),
                "input-bean field 'rating' of method 'createFilm'");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.WireCoercionError.ConditionBeanAtInputField.class) {
            return new no.sikt.graphitron.model.diagnostics.WireCoercionError.ConditionBeanAtInputField(
                "FilmWrap", "inner", "com.example.FilmFilter",
                "parameter 'inner' of condition method 'byFilter' in class 'com.example.Conditions'");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.WireCoercionError.ConditionJooqRecordCarrier.class) {
            return new no.sikt.graphitron.model.diagnostics.WireCoercionError.ConditionJooqRecordCarrier(
                "com.example.jooq.tables.records.FilmRecord",
                "parameter 'input' of condition method 'byFilter' in class 'com.example.Conditions'");
        }
        // PivotError sub-seal of AuthorError (@pivot classification). One sample per arm;
        // the residue loader's switch on Rejection.AuthorError catches them uniformly (Error
        // severity), and lspCodeOf forwards each arm's stable graphitron.pivot.* code.
        if (permit == no.sikt.graphitron.model.diagnostics.PivotError.NonNullSlot.class) {
            return new no.sikt.graphitron.model.diagnostics.PivotError.NonNullSlot("nn", "TranslatedTexts");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.PivotError.NonScalarSlot.class) {
            return new no.sikt.graphitron.model.diagnostics.PivotError.NonScalarSlot("nn", "TranslatedTexts");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.PivotError.DivergentSlotType.class) {
            return new no.sikt.graphitron.model.diagnostics.PivotError.DivergentSlotType(
                "nn", "TranslatedTexts", "String", "Int");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.PivotError.VocabularyNotTextEnum.class) {
            return new no.sikt.graphitron.model.diagnostics.PivotError.VocabularyNotTextEnum("Sprak");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.PivotError.SlotMissingFromVocabulary.class) {
            return new no.sikt.graphitron.model.diagnostics.PivotError.SlotMissingFromVocabulary(
                "se", "Sprak", List.of("nn", "nb"));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.PivotError.DuplicateSlotToken.class) {
            return new no.sikt.graphitron.model.diagnostics.PivotError.DuplicateSlotToken(
                "nob", List.of("nb", "bokmaal"));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.PivotError.ColumnUnresolved.class) {
            return new no.sikt.graphitron.model.diagnostics.PivotError.ColumnUnresolved(
                "on", "langcode", "film_translation", List.of("lang_code", "title_txt"));
        }
        if (permit == no.sikt.graphitron.model.diagnostics.PivotError.ValueTypeMismatch.class) {
            return new no.sikt.graphitron.model.diagnostics.PivotError.ValueTypeMismatch(
                "amount", "java.math.BigDecimal", "String");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.PivotError.ListReturn.class) {
            return new no.sikt.graphitron.model.diagnostics.PivotError.ListReturn("Film.titleTranslations");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.PivotError.UnsupportedReferencePath.class) {
            return new no.sikt.graphitron.model.diagnostics.PivotError.UnsupportedReferencePath(
                "Film.titleTranslations", "the path has 2 hops");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.PivotError.RecordBackedParent.class) {
            return new no.sikt.graphitron.model.diagnostics.PivotError.RecordBackedParent(
                "Holder.texts", "Holder");
        }
        if (permit == no.sikt.graphitron.model.diagnostics.PivotError.InvalidProjectionType.class) {
            return new no.sikt.graphitron.model.diagnostics.PivotError.InvalidProjectionType(
                "Film.titleTranslations", "Language", "is not a plain output type");
        }
        return null;
    }
}
