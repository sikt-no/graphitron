package no.sikt.graphitron.rewrite.test.services;

import java.util.List;

/**
 * Parameters and built members declared as Java arrays beside ones that are not: a class array, a
 * primitive array, an array of arrays, a type variable's array, a list and a plain class. The capture
 * states which are arrays and the component each holds. Never called.
 */
public final class DeclaredArrayShapes {

    private DeclaredArrayShapes() {}

    /** A built input whose members are filled through its canonical constructor. */
    public record Shapes(String[] titles, int[] ids, List<String> names, String title) {}

    public static String titles(String[] titles) {
        return String.join(",", titles);
    }

    public static String ids(int[] ids) {
        return String.valueOf(ids.length);
    }

    public static String grid(String[][] grid) {
        return String.valueOf(grid.length);
    }

    public static <T extends CharSequence> String any(T[] values) {
        return String.valueOf(values.length);
    }

    public static String names(List<String> names) {
        return String.join(",", names);
    }

    public static String title(String title) {
        return title;
    }

    public static String shapes(Shapes in) {
        return String.valueOf(in);
    }
}
