package no.sikt.graphitron.model.read;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * A value written out so that two values are equal exactly where their texts are, for a
 * {@link SourceStamp} of configuration. {@code toString} is not that: the order of a set or a map
 * can differ between JVMs, so an unchanged value would read as changed.
 *
 * <p>A record is written component by component, so a component added to one is in the text without
 * anybody asking for it. A list keeps its order; a set and a map are sorted. A type this does not
 * know is refused rather than written by its {@code toString}, which could leave out what differs.
 */
public final class ValueText {

    private ValueText() {}

    /**
     * The text of {@code value}.
     *
     * @throws IllegalArgumentException where the value holds a type this cannot write
     */
    public static String of(Object value) {
        return switch (value) {
            case null -> "null";
            case String text -> quoted(text);
            case Path path -> quoted(path.toString());
            case Boolean _, Integer _, Long _ -> value.toString();
            case Enum<?> constant -> constant.name();
            case Optional<?> optional -> optional.map(held -> "[" + of(held) + "]").orElse("[]");
            case OptionalInt optional -> optional.isPresent() ? "[" + optional.getAsInt() + "]" : "[]";
            case List<?> list -> list.stream().map(ValueText::of).collect(Collectors.joining(",", "[", "]"));
            case Set<?> set -> set.stream().map(ValueText::of).sorted().collect(Collectors.joining(",", "{", "}"));
            case Map<?, ?> map -> map.entrySet().stream()
                .map(entry -> of(entry.getKey()) + "=" + of(entry.getValue()))
                .sorted().collect(Collectors.joining(",", "{", "}"));
            case Record held -> record(held);
            default -> throw new IllegalArgumentException(
                "no text is defined for a " + value.getClass().getName());
        };
    }

    /** Led by its length, so no text inside one can be read as the end of it. */
    private static String quoted(String text) {
        return text.length() + ":" + text;
    }

    private static String record(Record held) {
        var out = new StringBuilder(held.getClass().getName()).append('(');
        for (RecordComponent component : held.getClass().getRecordComponents()) {
            out.append(component.getName()).append('=').append(of(read(component, held))).append(';');
        }
        return out.append(')').toString();
    }

    private static Object read(RecordComponent component, Record held) {
        try {
            var accessor = component.getAccessor();
            accessor.setAccessible(true);
            return accessor.invoke(held);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException("could not read " + component, e);
        }
    }
}
