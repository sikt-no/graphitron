package no.sikt.graphitron.rewrite.model;

/**
 * The four DML statement kinds {@code @mutation(typeName:)} can take. The walk reads it to tell a
 * mutation root INSERT, UPDATE or DELETE, the store's whole, from what it classifies itself, and
 * to word the {@code @table}-on-input deprecation per consuming verb.
 */
public enum DmlKind {
    INSERT, UPDATE, DELETE, UPSERT
}
