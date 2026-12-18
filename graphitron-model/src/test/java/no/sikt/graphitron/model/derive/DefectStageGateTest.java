package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.test.SchemaCatalog;
import no.sikt.graphitron.model.test.StageRuleFiles;
import no.sikt.graphitron.model.test.ThreadConfinedStore;
import org.jooq.DSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static no.sikt.graphitron.model.Tables.GRAPHITRON_DEFECT_TYPE;
import static no.sikt.graphitron.model.Tables.META_GATHERER_DEPENDENCY;
import static no.sikt.graphitron.model.Tables.META_RELATION;
import static no.sikt.graphitron.model.Tables.META_STAGE;
import static no.sikt.graphitron.model.Tables.META_STAGE_WRITE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

/**
 * A defect is raised by the stage holding its facts and keyed by it: nobody owns a code, so two stages
 * may raise one rule, and each stage stages and prunes the rows it raised under its own name. Each
 * stage that raises defects does so from rule files of its own, whose rows name that stage, or from
 * a Java writer stating its stage beside its statement; every such stage declares the write; and every
 * code the vocabulary declares is raised by some stage.
 *
 * <p>Read off the stages' folders rather than a roster kept here. A stage's defect rules are the
 * {@code *_entry_defect_rule}, {@code *_module_defect_rule} and {@code *_configuration_defect_rule}
 * files in its folder, one suffix per subtype of {@code graphitron_defect} a rule raises, read as views for the length of a case so their
 * relations are named as H2 states them. The codes a rule emits are its code literals and the
 * {@code CHECK} lists of the tables it reaches that carry a code column, which is how a defect
 * relation of its own feeds a rule. A Java writer states its stage and codes as constants beside the
 * statement that writes them, and is listed here.
 */
class DefectStageGateTest {

    private static final Pattern CODE_LITERAL = Pattern.compile("'([A-Z][A-Z0-9_]*)'");

    private static final Pattern STAGE_LITERAL = Pattern.compile("'([a-z][a-z0-9-]*)'");

    @Test
    @DisplayName("each defect rule names its own stage and no other, and emits codes")
    void eachRuleNamesItsOwnStage() {
        ThreadConfinedStore.run(dsl -> {
            var stages = new HashSet<>(dsl.select(META_STAGE.STAGE_NAME).from(META_STAGE)
                .fetch(META_STAGE.STAGE_NAME));
            var files = defectFiles();
            assertThat(files).as("the stages' defect rule files, or this gate checks nothing").isNotEmpty();
            StageRuleFiles.withViews(dsl, files, () -> files.forEach(rule -> {
                String view = rule.rule();
                assertThat(definitionColumns(dsl, view)).as(view + " has a stage column").contains("STAGE");
                var named = new TreeSet<String>();
                // A literal compared against, a directive name such as 'outbox' among them, names
                // what the rule reads, not the stage its rows name.
                String projected = definitionOf(dsl, view)
                    .replaceAll("(=|<>)\\s*'[^']*'", "")
                    .replaceAll("(?i)\\bIN\\s*\\([^)]*\\)", "");
                var m = STAGE_LITERAL.matcher(projected);
                while (m.find()) {
                    if (stages.contains(m.group(1))) {
                        named.add(m.group(1));
                    }
                }
                assertThat(named).as(view + "'s rows name the stage that raises them, "
                        + rule.stage() + ", and no other")
                    .containsExactly(rule.stage());
                assertThat(codesEmittedBy(dsl, view)).as(view + " emits codes, or this gate checks nothing")
                    .isNotEmpty();
            }));
        });
    }

    @Test
    @DisplayName("each Java writer of graphitron_entry_defect states its stage and codes")
    void eachJavaWriterStatesItsStage() {
        ThreadConfinedStore.run(dsl -> javaWriters().forEach((stage, codes) -> {
            assertThat(codes).as("a writer listed with no codes checks nothing").isNotEmpty();
            assertThat(dsl.fetchExists(META_STAGE, META_STAGE.STAGE_NAME.eq(stage)))
                .as(stage + " is a meta_stage row").isTrue();
        }));
    }

    /**
     * A stage raising defects of a subtype writes the supertype in the same staged merge, so it
     * declares both relations.
     */
    @Test
    @DisplayName("every stage raising defects declares that it writes its subtype and graphitron_defect")
    void everyRaisingStageDeclaresTheWrite() {
        ThreadConfinedStore.run(dsl -> {
            var raising = new TreeMap<String, Set<String>>();
            javaWriters().keySet().forEach(stage -> raising
                .computeIfAbsent("graphitron_entry_defect", k -> new TreeSet<>()).add(stage));
            defectFiles().forEach(rule -> raising
                .computeIfAbsent(subtypeOf(rule), k -> new TreeSet<>()).add(rule.stage()));
            var all = new TreeSet<String>();
            raising.values().forEach(all::addAll);
            raising.put("graphitron_defect", all);
            raising.forEach((relation, stages) -> {
                var declared = new TreeSet<String>(dsl.select(META_STAGE_WRITE.STAGE_NAME).from(META_STAGE_WRITE)
                    .where(META_STAGE_WRITE.RELATION_NAME.eq(relation))
                    .fetch(META_STAGE_WRITE.STAGE_NAME));
                assertThat(declared).as("the stages meta_stage_write says write " + relation
                        + ", against the stages raising its defects")
                    .containsAll(stages);
            });
        });
    }

    /**
     * A caller names the subtype it writes by a {@link DefectSupertype.Subtype}, whose name is the kind
     * the prune slices by, so the handle has to be the DDL's: each constant's name is what its table's
     * {@code kind} generates, the constants are the kinds {@code graphitron_defect} admits, and every
     * relation referencing {@code graphitron_defect} by its kind is some constant's table. A subtype
     * added to the DDL fails here until it has a handle.
     */
    @Test
    @DisplayName("each DefectSupertype.Subtype is the DDL's subtype of its kind, and every subtype has one")
    void eachSubtypeHandleIsTheDdls() {
        ThreadConfinedStore.run(dsl -> {
            var handles = new TreeMap<String, String>();
            for (var subtype : DefectSupertype.Subtype.values()) {
                handles.put(subtype.table().getName().toUpperCase(java.util.Locale.ROOT), subtype.name());
            }
            handles.forEach((table, kind) -> assertThat(dsl.fetchOptional("""
                    SELECT generation_expression FROM information_schema.columns
                     WHERE table_schema = 'PUBLIC' AND table_name = ? AND column_name = 'KIND'""", table)
                    .map(row -> row.get(0, String.class)).orElse(null))
                .as(table + "'s kind generates " + kind)
                .isEqualTo("'" + kind + "'"));

            var admitted = new TreeSet<String>();
            catalog(dsl).checks("graphitron_defect").stream()
                .filter(clause -> clause.contains("KIND"))
                .forEach(clause -> {
                    var m = CODE_LITERAL.matcher(clause);
                    while (m.find()) {
                        admitted.add(m.group(1));
                    }
                });
            assertThat(admitted).as("the kinds graphitron_defect admits, against the Subtype constants")
                .containsExactlyInAnyOrderElementsOf(handles.values());

            var subtypes = new TreeSet<String>();
            catalog(dsl).tableTypes().keySet().forEach(table -> catalog(dsl).foreignKeys(table).stream()
                .filter(key -> "GRAPHITRON_DEFECT".equals(key.referenced()) && key.columns().contains("KIND"))
                .forEach(key -> subtypes.add(table)));
            assertThat(subtypes).as("the relations keyed into graphitron_defect by its kind, against the"
                    + " Subtype constants' tables")
                .containsExactlyInAnyOrderElementsOf(handles.keySet());
        });
    }

    @Test
    @DisplayName("every declared code is raised by some stage")
    void everyCodeIsRaised() {
        ThreadConfinedStore.run(dsl -> {
            var raised = new TreeSet<String>();
            var files = defectFiles();
            StageRuleFiles.withViews(dsl, files,
                () -> files.forEach(file -> raised.addAll(codesEmittedBy(dsl, file.rule()))));
            javaWriters().values().forEach(raised::addAll);
            var declared = new TreeSet<String>(dsl.select(GRAPHITRON_DEFECT_TYPE.CODE)
                .from(GRAPHITRON_DEFECT_TYPE).fetch(GRAPHITRON_DEFECT_TYPE.CODE));
            declared.removeAll(raised);
            assertThat(declared).as("codes the vocabulary declares and no stage raises").isEmpty();
        });
    }

    @Test
    @DisplayName("each rule's gatherer may read every table its rule reaches")
    void eachRulesGathererCanReadItsInputs() {
        ThreadConfinedStore.run(dsl -> {
            var files = defectFiles();
            StageRuleFiles.withViews(dsl, files, () -> files.forEach(rule -> {
                String view = rule.rule();
                String gatherer = gathererOf(dsl, rule.stage());
                assertThat(gatherer).as("the gatherer running " + view + "'s stage is the one whose folder holds it")
                    .isEqualTo(rule.gatherer());
                assertThat(unreadable(dsl, gatherer, view))
                    .as("tables " + view + " reaches whose owner " + gatherer
                        + " neither owns nor declares a dependency on in meta_gatherer_dependency")
                    .isEmpty();
            }));
        });
    }

    /** The tables {@code rule} reaches whose owner {@code gatherer} neither owns nor may read. */
    private static Set<String> unreadable(DSLContext dsl, String gatherer, String rule) {
        var readable = readableBy(dsl, gatherer);
        var unreadable = new TreeSet<String>();
        for (String table : ViewReferences.tablesReachedBy(dsl, rule)) {
            String tableOwner = dsl.select(META_RELATION.OWNER_NAME).from(META_RELATION)
                .where(META_RELATION.RELATION_NAME.eq(table))
                .fetchOne(META_RELATION.OWNER_NAME);
            if (tableOwner != null && !readable.contains(tableOwner)) {
                unreadable.add(table + " (" + tableOwner + ")");
            }
        }
        return unreadable;
    }

    /**
     * The defect subtypes a rule file raises rows of, by the suffix of the file's name: each subtype of
     * {@code graphitron_defect} a stage raises from a rule.
     */
    private static final Map<String, String> SUBTYPE_RULE_SUFFIXES = Map.of(
        "_entry_defect_rule", "graphitron_entry_defect",
        "_module_defect_rule", "graphitron_module_defect",
        "_configuration_defect_rule", "graphitron_configuration_defect",
        // An argMapping string's refused entries, from which the stage raises the string's entry
        // defect once per code, each entry a part of its detail.
        "_entry_defect_pair_rule", "graphitron_entry_defect",
        // A type's contesting backing classes, from which the stage raises the type's entry defect
        // once per code, each class a part of its detail.
        "_entry_defect_part_rule", "graphitron_entry_defect");

    /** The stages' defect rules kept as files of their own, which raise rows of a defect subtype. */
    static java.util.List<StageRuleFiles.RuleFile> defectFiles() {
        return StageRuleFiles.all().stream()
            .filter(file -> SUBTYPE_RULE_SUFFIXES.keySet().stream().anyMatch(file.rule()::endsWith))
            .toList();
    }

    /** The defect subtype {@code rule} raises rows of. */
    private static String subtypeOf(StageRuleFiles.RuleFile rule) {
        return SUBTYPE_RULE_SUFFIXES.entrySet().stream()
            .filter(suffix -> rule.rule().endsWith(suffix.getKey()))
            .map(Map.Entry::getValue)
            .findFirst()
            .orElseThrow();
    }

    /**
     * The Java writers of {@code graphitron_entry_defect}, keyed by the stage each states, with the
     * codes each states beside its statement: {@link Steps} writes the walk's defects inside
     * {@link OccurrenceDepths}.
     */
    private static Map<String, List<String>> javaWriters() {
        return Map.of(Steps.STAGE, Steps.ENTRY_DEFECT_CODES);
    }

    /** The gatherer whose anchor phase runs {@code stage}. */
    private static String gathererOf(DSLContext dsl, String stage) {
        return dsl.select(META_STAGE.GATHERER_NAME).from(META_STAGE)
            .where(META_STAGE.STAGE_NAME.eq(stage)).fetchSingle(META_STAGE.GATHERER_NAME);
    }

    /** The gatherer itself and every gatherer it declares it may read. */
    private static Set<String> readableBy(DSLContext dsl, String gatherer) {
        var out = new HashSet<String>(dsl.select(META_GATHERER_DEPENDENCY.DEPENDS_ON)
            .from(META_GATHERER_DEPENDENCY)
            .where(META_GATHERER_DEPENDENCY.GATHERER_NAME.eq(gatherer))
            .fetch(META_GATHERER_DEPENDENCY.DEPENDS_ON));
        out.add(gatherer);
        return out;
    }

    /** The stored definition of {@code view}. */
    private static String definitionOf(DSLContext dsl, String view) {
        String definition = catalog(dsl).viewDefinition(view);
        if (definition == null) {
            throw new IllegalStateException("no view " + view);
        }
        return definition;
    }

    /**
     * The schema's catalog, read once with the stages' rule files as views, which are the same in
     * every case.
     */
    private static SchemaCatalog catalog;

    private static synchronized SchemaCatalog catalog(DSLContext dsl) {
        if (catalog == null) {
            catalog = SchemaCatalog.of(dsl);
        }
        return catalog;
    }

    /** What {@link #codesEmittedBy} found for each rule, which every case asks of the same files. */
    private static final java.util.Map<String, Set<String>> CODES = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The defect codes a read of {@code rule} can emit: code literals in every view body the read
     * expands, and the {@code CHECK} lists of the tables it reaches, kept to the strings that are
     * {@code graphitron_defect_type} codes.
     */
    private static Set<String> codesEmittedBy(DSLContext dsl, String rule) {
        var codes = CODES.get(rule);
        if (codes == null) {
            codes = emittedBy(dsl, rule);
            CODES.put(rule, codes);
        }
        return codes;
    }

    private static Set<String> emittedBy(DSLContext dsl, String rule) {
        var known = new HashSet<>(dsl.select(GRAPHITRON_DEFECT_TYPE.CODE).from(GRAPHITRON_DEFECT_TYPE)
            .fetch(GRAPHITRON_DEFECT_TYPE.CODE));
        var texts = new java.util.ArrayList<String>();
        for (String view : ViewReferences.viewsEvaluatedBy(dsl, List.of(rule))) {
            texts.add(definitionOf(dsl, view));
        }
        for (String reached : ViewReferences.tablesReachedBy(dsl, rule)) {
            // A stated vocabulary whose rows name a code, as graphitron_claim_inclusion names the
            // defect a pair of claims is reported under, emits the codes its rows hold.
            if (!reached.equalsIgnoreCase("graphitron_defect_type")
                    && dsl.fetchExists(dsl.selectOne().from(table(name("META_STATED_RELATION")))
                        .where(field(name("RELATION_NAME"), String.class).equalIgnoreCase(reached)))
                    && catalog(dsl).columns(reached).contains("CODE")) {
                dsl.selectDistinct(field(name("CODE"), String.class))
                    .from(table(name(reached.toUpperCase(java.util.Locale.ROOT))))
                    .where(field(name("CODE")).isNotNull())
                    .fetch(0, String.class)
                    .forEach(code -> texts.add("'" + code + "'"));
            }
            texts.addAll(catalog(dsl).checks(reached));
        }
        var out = new LinkedHashSet<String>();
        for (String text : texts) {
            var m = CODE_LITERAL.matcher(text);
            while (m.find()) {
                if (known.contains(m.group(1))) {
                    out.add(m.group(1));
                }
            }
        }
        return out;
    }

    /** The view's columns, upper case, as the catalog lists them. */
    private static java.util.Set<String> definitionColumns(org.jooq.DSLContext dsl, String view) {
        return new java.util.TreeSet<>(catalog(dsl).columns(view));
    }
}
