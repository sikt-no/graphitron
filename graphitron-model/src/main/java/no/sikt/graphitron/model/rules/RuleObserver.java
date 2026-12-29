package no.sikt.graphitron.model.rules;

import org.jooq.DSLContext;

import java.util.List;

/**
 * What {@link RuleText} tells of each rule it runs where {@link RuleText#OBSERVER} names one. It is
 * told of a run once, while the store holds what the rule read, which it no longer does when the
 * reading is over: a stage table is emptied, and a level read by depth is added to. That is before
 * the statement where its rows are not counted, the rule being read as a derived table, or where the
 * rule names the relation it writes, and right after it otherwise. That holds what the rule read
 * because no rule reads its target through a view, nor the stage table it fills.
 *
 * <p>{@code path} is the rule, {@code <gatherer>/<stage>/<rule>}, {@code text} its text as the file
 * holds it, naming its parameters {@code ?1} and on, and {@code parameters} what they bind,
 * {@code ?1} first.
 */
public interface RuleObserver {

    /** The rule is about to run on {@code dsl}. */
    void running(DSLContext dsl, String path, String text, List<Object> parameters);

    /** The rule has run on {@code dsl}, stating {@code rows} rows. */
    void ran(DSLContext dsl, String path, String text, List<Object> parameters, int rows);
}
