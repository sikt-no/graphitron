package no.sikt.graphitron.rewrite.test.services;

import no.sikt.graphitron.rewrite.test.jooq.public_.tables.records.MutationScopeMarkerRecord;
import org.jooq.DSLContext;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.DSL;

/**
 * Fixture for the owned path's one-transaction-per-mutation-field contract: {@code @service}
 * mutations that write marker rows into {@code mutation_scope_marker} and then end the ways a
 * field can end, so {@code MutationScopeExecutionTest} can read back which writes survived. Every
 * write runs on the {@code DSLContext} graphitron hands the service, in autocommit as far as this
 * code can tell; the field's transaction is what decides whether the rows stay.
 */
public final class MutationScopeService {

    private MutationScopeService() {}

    /** Writes one marker row and returns the marker. */
    public static String writeOne(DSLContext dsl, String marker) {
        insert(dsl, marker);
        return marker;
    }

    /** Writes two marker rows, then throws an exception no {@code @error} channel claims. */
    public static String writeTwiceThenThrow(DSLContext dsl, String marker) {
        insert(dsl, marker);
        insert(dsl, marker);
        throw new IllegalStateException("mutation-scope fixture: failing after two writes");
    }

    /**
     * Writes a marker row inside a transaction of its own, which commits as it leaves it, then throws
     * an exception no {@code @error} channel claims. Under {@code transactionControl: SERVICE} the
     * transaction is the service's own, so its row survives the field's failure.
     */
    public static String writeOwnThenThrow(DSLContext dsl, String marker) {
        dsl.transaction(tx -> insert(DSL.using(tx), marker));
        throw new IllegalStateException("mutation-scope fixture: failing after its own commit");
    }

    /** Writes two marker rows, then throws the exception the field's {@code @error} channel claims. */
    public static MutationScopeRefusedPayload writeTwiceThenRefuse(DSLContext dsl, String marker) {
        insert(dsl, marker);
        insert(dsl, marker);
        throw new MutationScopeRefusedException("refused after two writes");
    }

    /**
     * Writes a marker row, runs a statement that fails, catches it and returns normally. On
     * PostgreSQL the failed statement aborts the transaction, so the write cannot commit.
     */
    public static String writeThenCatchAFailedStatement(DSLContext dsl, String marker) {
        insert(dsl, marker);
        try {
            dsl.execute("select 1 / 0");
        } catch (DataAccessException expected) {
            // The service decides the failure is not fatal; the database has already decided otherwise.
        }
        return marker;
    }

    /**
     * Writes a marker row and a child row whose deferred foreign key names no parent: both
     * statements succeed, and the commit fails.
     */
    public static String writeADeferredOrphan(DSLContext dsl, String marker) {
        insert(dsl, marker);
        dsl.execute("insert into mutation_scope_deferred_child (parent_id, marker) values (-1, ?)", marker);
        return marker;
    }

    /**
     * Writes a marker row, then another inside a nested transaction that succeeds. The nested scope
     * is a savepoint in the field's transaction, released as it leaves, and nothing commits until the
     * field does.
     */
    public static String nestedScopeSucceeds(DSLContext dsl, String marker) {
        insert(dsl, marker);
        dsl.transaction(tx -> insert(DSL.using(tx), marker));
        return marker;
    }

    /**
     * Writes a marker row, opens a nested transaction that writes and then throws, catches the
     * exception, writes again and returns normally. The nested scope rolls back to its savepoint,
     * taking only its own row, and the field commits the other two.
     */
    public static String nestedScopeFailsAndIsCaught(DSLContext dsl, String marker) {
        insert(dsl, marker);
        try {
            dsl.transaction(tx -> {
                insert(DSL.using(tx), marker);
                throw new IllegalStateException("mutation-scope fixture: the nested scope fails");
            });
        } catch (IllegalStateException expected) {
            // The service decides the nested failure is not fatal.
        }
        insert(dsl, marker);
        return marker;
    }

    /**
     * Writes a marker row, opens a nested transaction that fails on a SQL error, catches it and
     * writes again. The rollback to the nested scope's savepoint clears the failed statement, so on
     * PostgreSQL too the transaction is usable and the next statement runs.
     */
    public static String nestedSqlFailureIsCaught(DSLContext dsl, String marker) {
        insert(dsl, marker);
        try {
            dsl.transaction(tx -> DSL.using(tx).execute("select 1 / 0"));
        } catch (DataAccessException expected) {
            // The service decides the failure is not fatal; the database has already decided otherwise.
        }
        insert(dsl, marker);
        return marker;
    }

    /** Writes a marker row, then opens a nested transaction that throws, and does not catch it. */
    public static String nestedScopeFailsUncaught(DSLContext dsl, String marker) {
        insert(dsl, marker);
        dsl.transaction(tx -> {
            throw new IllegalStateException("mutation-scope fixture: the nested scope fails and is not caught");
        });
        return marker;
    }

    /**
     * A Query field's service that opens a transaction of its own, nests another inside it, and
     * catches the nested failure. The nested scope rolls back to its savepoint, and the outer
     * transaction commits.
     */
    public static String queryNestedFailureIsCaught(DSLContext dsl, String marker) {
        return dsl.transactionResult(outer -> {
            try {
                DSL.using(outer).transaction(inner -> {
                    throw new IllegalStateException("mutation-scope fixture: the nested scope fails");
                });
            } catch (IllegalStateException expected) {
                // The service decides the nested failure is not fatal.
            }
            return marker;
        });
    }

    /**
     * A batch that tolerates a failing item, the shape of a per-item sweep: one transaction of its
     * own, and inside it one nested transaction per marker, each writing its row. The item whose
     * marker is {@code failing} throws after it wrote; the service catches that, skips the item and
     * carries on. Each nested transaction is a savepoint, so the failing item's row is undone and the
     * others commit. Answers the markers that failed.
     */
    public static java.util.List<String> batchSkippingTheFailingItem(DSLContext dsl, java.util.List<String> markers,
                                                                     String failing) {
        return dsl.transactionResult(outer -> {
            var failures = new java.util.ArrayList<String>();
            for (String marker : markers) {
                try {
                    DSL.using(outer).transaction(item -> {
                        insert(DSL.using(item), marker);
                        if (marker.equals(failing)) {
                            throw new IllegalStateException("mutation-scope fixture: this item fails");
                        }
                    });
                } catch (IllegalStateException skipped) {
                    failures.add(marker);
                }
            }
            return failures;
        });
    }

    /**
     * Writes a marker row and returns a payload whose {@code failing} field throws when it is
     * read, so the failure lands under the field's path after the service has returned.
     */
    public static MutationScopeWrittenPayload writeThenReturnAFailingPayload(DSLContext dsl, String marker) {
        insert(dsl, marker);
        return new MutationScopeWrittenPayload(marker, null);
    }

    /** How many marker rows carry {@code marker}, as the field's transaction sees them. */
    public static Integer countMarkers(DSLContext dsl, String marker) {
        return dsl.fetchCount(DSL.table("mutation_scope_marker"), DSL.field("marker", String.class).eq(marker));
    }

    /** A child of a written marker that fails whenever it is read. */
    public static java.util.Map<MutationScopeMarkerRecord, String> failOnRead(java.util.Set<MutationScopeMarkerRecord> markers) {
        throw new IllegalStateException("mutation-scope fixture: failing to read " + markers.size() + " marker(s)");
    }

    /** A Query field's service that takes no {@code DSLContext} and fails before it could use one. */
    public static String queryFailsWithoutDatabase(String marker) {
        throw new IllegalStateException("mutation-scope fixture: failing without a database");
    }

    /** Touches no database. */
    public static String noDatabase(String marker) {
        return marker;
    }

    /**
     * Commits two transactions of its own, one marker row in each. Under
     * {@code transactionControl: SERVICE} with an {@code @outbox}, each carries its own message.
     */
    public static String commitTwice(DSLContext dsl, String marker) {
        dsl.transaction(tx -> insert(DSL.using(tx), marker));
        dsl.transaction(tx -> insert(DSL.using(tx), marker));
        return marker;
    }

    /** Opens a transaction of its own that only reads, a plain read that locks nothing. */
    public static String readInATransaction(DSLContext dsl, String marker) {
        dsl.transaction(tx -> DSL.using(tx).fetchCount(DSL.table("mutation_scope_marker")));
        return marker;
    }

    /**
     * Opens a transaction of its own asked to be read-only and serializable, and answers what the
     * database says it is.
     */
    public static String readInAReadOnlyTransaction(DSLContext dsl, String marker) {
        return dsl.transactionResult(tx -> DSL.using(tx).fetchValue("show transaction_read_only")
            + " " + DSL.using(tx).fetchValue("show transaction_isolation"),
            org.jooq.Readonly.READONLY, org.jooq.Isolation.SERIALIZABLE);
    }

    /**
     * Rolls its first transaction back, then commits two: a begin message is written again in the
     * transaction after one that rolled back, and a continuation in each after one that committed.
     */
    public static String rollBackThenCommitTwice(DSLContext dsl, String marker) {
        try {
            dsl.transaction(tx -> {
                insert(DSL.using(tx), marker);
                throw new IllegalStateException("mutation-scope fixture: its first transaction fails");
            });
        } catch (IllegalStateException expected) {
            // The service decides the failure is not fatal; its first transaction rolled back.
        }
        dsl.transaction(tx -> insert(DSL.using(tx), marker));
        dsl.transaction(tx -> insert(DSL.using(tx), marker));
        return marker;
    }

    /** Writes a marker row in a transaction of its own that fails, catches the failure and returns. */
    public static String writeThenRollBackItsOwn(DSLContext dsl, String marker) {
        try {
            dsl.transaction(tx -> {
                insert(DSL.using(tx), marker);
                throw new IllegalStateException("mutation-scope fixture: its own transaction fails");
            });
        } catch (IllegalStateException expected) {
            // The service decides the failure is not fatal; its transaction rolled back.
        }
        return marker;
    }

    /** Writes a marker row in a transaction of its own, and another in one nested inside it, a savepoint. */
    public static String writeInANestedTransaction(DSLContext dsl, String marker) {
        dsl.transaction(outer -> {
            insert(DSL.using(outer), marker);
            DSL.using(outer).transaction(inner -> insert(DSL.using(inner), marker));
        });
        return marker;
    }

    /**
     * Writes a marker row in a transaction of its own and then makes that transaction read-only, so a
     * statement run in it before it commits, such as an {@code @outbox} message, fails.
     */
    public static String writeThenMakeItsTransactionReadOnly(DSLContext dsl, String marker) {
        dsl.transaction(tx -> {
            insert(DSL.using(tx), marker);
            DSL.using(tx).execute("set transaction read only");
        });
        return marker;
    }

    /**
     * Writes a marker row outside any transaction, so it commits on its own. Used by the warning
     * test alone, so the calling method the write is reported under is this one and no other test
     * has used it first.
     */
    public static String writeOutsideATransactionForWarning(DSLContext dsl, String marker) {
        dsl.insertInto(DSL.table("mutation_scope_marker"), DSL.field("marker", String.class))
            .values(marker)
            .execute();
        return marker;
    }

    private static void insert(DSLContext dsl, String marker) {
        dsl.insertInto(DSL.table("mutation_scope_marker"), DSL.field("marker", String.class))
            .values(marker)
            .execute();
    }
}
