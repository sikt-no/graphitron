package no.sikt.graphitron.model.boot;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The checks made on the text of a query from outside before {@link StoreQueryReader} runs it. The
 * reader's grant already refuses every write; these are for what the grant lets through and the
 * database offers no way to ask about: a second statement, which could change the session, and
 * {@code FOR UPDATE}, which locks rows the store's writer then fails on.
 *
 * <p>A filter on the text, kept by hand, so it stays small by refusing what it would otherwise have
 * to understand. It blanks out quoted text and comments and looks at what is left. H2 quotes in two
 * further ways, with backquotes and with doubled dollar signs, and rewrites JDBC escapes in braces
 * before it parses; each could hide text from this scan, none is needed to ask a question, and
 * each is refused.
 */
final class ReaderSql {

    private static final Pattern FOR_UPDATE = Pattern.compile(
        "(?<![\\p{L}\\p{N}_$])FOR[\\s\\p{Z}\\p{Cc}]+UPDATE(?![\\p{L}\\p{N}_$])", Pattern.CASE_INSENSITIVE);

    private ReaderSql() {}

    /** Why {@code sql} is not run, or empty where nothing here stands in its way. */
    static Optional<String> refusal(String sql) {
        var bare = new StringBuilder();
        int at = 0;
        while (at < sql.length()) {
            char c = sql.charAt(at);
            if (c == '\'' || c == '"') {
                // A doubled quote inside is two quoted texts side by side, which blanks the same.
                int close = sql.indexOf(c, at + 1);
                if (close < 0) {
                    return Optional.of("a quote opened with " + c + " is never closed");
                }
                bare.append(c).append(c);
                at = close + 1;
            } else if (sql.startsWith("--", at) || sql.startsWith("//", at)) {
                while (at < sql.length() && sql.charAt(at) != '\n' && sql.charAt(at) != '\r') {
                    at++;
                }
                bare.append(' ');
            } else if (sql.startsWith("/*", at)) {
                at = pastBlockComment(sql, at);
                if (at < 0) {
                    return Optional.of("a comment opened with /* is never closed");
                }
                bare.append(' ');
            } else if (c == '`' || c == '{' || c == '}' || sql.startsWith("$$", at)) {
                return Optional.of("backquotes, braces and $$ are not read here; quote text with ' and names with \"");
            } else {
                bare.append(c);
                at++;
            }
        }
        String text = bare.toString();
        int semicolon = text.indexOf(';');
        String first = semicolon < 0 ? text : text.substring(0, semicolon);
        if (first.isBlank()) {
            return Optional.of("there is no statement to run");
        }
        if (semicolon >= 0 && !text.substring(semicolon + 1).isBlank()) {
            return Optional.of("there is more than one statement, and one is run at a time");
        }
        if (FOR_UPDATE.matcher(text).find()) {
            return Optional.of("FOR UPDATE locks rows, and only a statement that reads is run");
        }
        return Optional.empty();
    }

    /** The offset past the block comment opening at {@code from}, comments nesting, or -1. */
    private static int pastBlockComment(String sql, int from) {
        int depth = 0;
        int at = from;
        while (at < sql.length()) {
            if (sql.startsWith("/*", at)) {
                depth++;
                at += 2;
            } else if (sql.startsWith("*/", at)) {
                depth--;
                at += 2;
                if (depth == 0) {
                    return at;
                }
            } else {
                at++;
            }
        }
        return -1;
    }
}
