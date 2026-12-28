package no.sikt.graphitron.rewrite.test.nameless;

import org.jooq.Condition;
import org.jooq.Table;
import org.jooq.impl.DSL;

/**
 * Conditions compiled without {@code -parameters}: their classfile names no parameter, so no argument or
 * argMapping entry can name a value parameter, while the table parameter needs no name. Never called.
 */
public final class NamelessConditions {

    private NamelessConditions() {}

    public static Condition any(Table<?> table) {
        return DSL.noCondition();
    }

    public static Condition titled(Table<?> table, String title) {
        return DSL.noCondition();
    }
}
