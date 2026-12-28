package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.conditions.FilmTitleFilter;
import no.sikt.graphitron.rewrite.test.conditions.FilmTitleSetFilter;

import java.util.Set;
import java.util.TreeSet;

/**
 * A {@code @service} taking the bean a {@code @condition} on the same parent also takes, so the
 * generated fetchers class and conditions class each host a builder for one bean class side by side.
 */
public final class FilmTitleEchoService {

    private FilmTitleEchoService() {}

    /** The filter's title, as the service received it. */
    public static String echo(FilmTitleFilter by) {
        return by == null ? null : by.title();
    }

    /** The filters' titles as the service received them, a {@code Set}, sorted for the answer. */
    public static String echoSet(Set<FilmTitleFilter> by) {
        if (by == null) return null;
        var titles = new TreeSet<String>();
        by.forEach(f -> titles.add(f.title()));
        return by.size() + ":" + String.join(",", titles);
    }

    /** The titles as the service received them, a {@code Set}, sorted for the answer. */
    public static String titleSet(Set<String> titles) {
        return titles == null ? null : titles.size() + ":" + String.join(",", new TreeSet<>(titles));
    }

    /** The bean's titles, a member taking them as a {@code Set}. */
    public static String echoSetBean(FilmTitleSetFilter by) {
        return by == null || by.titles() == null ? null : String.join(",", new TreeSet<>(by.titles()));
    }
}
