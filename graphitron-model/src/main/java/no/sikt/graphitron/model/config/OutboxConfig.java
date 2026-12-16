package no.sikt.graphitron.model.config;

import no.sikt.graphitron.model.grammar.ArgMappingSigil;
import no.sikt.graphitron.model.selection.GraphQLSelectionParseException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The {@code <outbox>} block as authored: where the messages of every {@code @outbox} field go.
 * Strings only, as {@link SessionStateConfig} is, because what the names resolve to is a question
 * for the store's derivation against the jOOQ catalog and never something to resolve here.
 *
 * <p>Both targets may be present, and neither: a configuration that names no target, or both, is
 * recorded as written and reported as a defect at every {@code @outbox} it affects, and, where
 * {@code <begin><fields>} is {@code EVERY_MUTATION} and every mutation writer depends on the block
 * with or without an {@code @outbox}, at the configuration element itself. The only faults raised
 * while the pom is read are the ones with no meaning even as data: a blank element, and a
 * payload mapping that does not parse, which would otherwise write no entries and drop the
 * payload's keys without a word.
 *
 * @param table      the {@code <table>} element, the outbox table graphitron inserts into
 * @param function   the {@code <function>} element, the database function or procedure it calls
 *                   once per message
 * @param columns    the {@code <columns>} role bindings (role to column name) of the table target,
 *                   in written order
 * @param parameters the {@code <parameters>} role bindings (role to parameter name) of the
 *                   function target, in written order
 * @param payload    the {@code <payload>} argMapping every message carries, as written
 * @param begin      the {@code <begin>} element, present when the build turns begin messages on
 */
public record OutboxConfig(Optional<String> table, Optional<String> function,
                           Map<String, String> columns, Map<String, String> parameters,
                           Optional<String> payload, Optional<Begin> begin) {

    /** No {@code <outbox>} block at all. */
    private static final OutboxConfig NONE = new OutboxConfig(Optional.empty(), Optional.empty(),
        Map.of(), Map.of(), Optional.empty(), Optional.empty());

    public OutboxConfig {
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(function, "function");
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(begin, "begin");
        columns = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(columns));
        parameters = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(parameters));
    }

    /**
     * The {@code <begin>} element: its presence turns begin messages on, for the fields its
     * {@code <fields>} names, and its children say what a begin message carries where a field does not
     * override it. An empty {@code <begin/>} turns them on with the common payload only, for every
     * field with {@code @outbox}.
     *
     * @param event   the {@code <event>} element, the begin message's event, as written
     * @param payload the {@code <payload>} argMapping a begin message carries, as written
     * @param fields  the {@code <fields>} element as written, which fields write a begin message:
     *                {@code WITH_OUTBOX} or {@code EVERY_MUTATION}, absent read as the first; a value
     *                other than the two is a defect the store raises, not a fault here
     */
    public record Begin(Optional<String> event, Optional<String> payload, Optional<String> fields) {
        public Begin {
            Objects.requireNonNull(event, "event");
            Objects.requireNonNull(payload, "payload");
            Objects.requireNonNull(fields, "fields");
        }

        /** A {@code <begin>} with no {@code <fields>}. */
        public Begin(Optional<String> event, Optional<String> payload) {
            this(event, payload, Optional.empty());
        }
    }

    /** The no-configuration form. */
    public static OutboxConfig none() {
        return NONE;
    }

    /** Whether the pom carried an {@code <outbox>} block. */
    public boolean isConfigured() {
        return !equals(NONE);
    }

    /** As {@link #from(String, String, Map, Map, String, boolean, String, String, String)} with no {@code <begin>}. */
    public static OutboxConfig from(String table, String function, Map<String, String> columns,
                                    Map<String, String> parameters, String payload) {
        return from(table, function, columns, parameters, payload, false, null, null, null);
    }

    /** As {@link #from(String, String, Map, Map, String, boolean, String, String, String)} with no {@code <fields>}. */
    public static OutboxConfig from(String table, String function, Map<String, String> columns,
                                    Map<String, String> parameters, String payload,
                                    boolean begin, String beginEvent, String beginPayload) {
        return from(table, function, columns, parameters, payload, begin, beginEvent, beginPayload, null);
    }

    /**
     * Reconciles the raw {@code <outbox>} strings, or throws {@link IllegalArgumentException}
     * naming a present-but-blank element or a payload mapping that does not parse. {@code null}
     * means the element was absent; {@code begin} says whether {@code <begin>} was written, since an
     * empty one is a configuration of its own. {@code beginFields} is kept as written: whether it
     * names one of the two values is the store's to judge, at the element.
     */
    public static OutboxConfig from(String table, String function, Map<String, String> columns,
                                    Map<String, String> parameters, String payload,
                                    boolean begin, String beginEvent, String beginPayload,
                                    String beginFields) {
        var cols = columns == null ? Map.<String, String>of() : columns;
        var params = parameters == null ? Map.<String, String>of() : parameters;
        if (table == null && function == null && cols.isEmpty() && params.isEmpty() && payload == null
            && !begin) {
            return none();
        }
        Optional<Begin> beginConfig = begin
            ? Optional.of(new Begin(present(beginEvent, "<begin><event>"),
                mapping(beginPayload, "<begin><payload>"), present(beginFields, "<begin><fields>")))
            : Optional.empty();
        return new OutboxConfig(
            present(table, "<table>"), present(function, "<function>"),
            roles(cols, "<columns>"), roles(params, "<parameters>"), mapping(payload, "<payload>"),
            beginConfig);
    }

    private static Optional<String> mapping(String payload, String element) {
        var present = present(payload, element);
        present.ifPresent(written -> {
            try {
                ArgMappingSigil.entries(written);
            } catch (GraphQLSelectionParseException e) {
                throw new IllegalArgumentException(
                    "<outbox>'s " + element + " does not parse: " + e.getMessage()
                        + "; write each entry as key: path, separated by commas", e);
            }
        });
        return present;
    }

    private static Optional<String> present(String value, String element) {
        if (value == null) {
            return Optional.empty();
        }
        if (value.isBlank()) {
            throw new IllegalArgumentException(
                "<outbox>'s " + element + " is blank; remove the element if it is not used");
        }
        return Optional.of(value.trim());
    }

    private static Map<String, String> roles(Map<String, String> raw, String element) {
        var out = new LinkedHashMap<String, String>();
        raw.forEach((role, name) -> {
            if (role == null || role.isBlank() || name == null || name.isBlank()) {
                throw new IllegalArgumentException(
                    "<outbox>'s " + element + " has an entry with a blank name or value");
            }
            out.put(role.trim(), name.trim());
        });
        return out;
    }
}
