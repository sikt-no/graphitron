package org.jooq.impl;

/**
 * A class under the name jOOQ's runtime gives its updatable record base, and no record: an entry
 * ahead of the runtime on a classpath shadows the runtime's copy with it, so a generated record
 * extending the name extends this class in that graph.
 */
public class UpdatableRecordImpl {
}
