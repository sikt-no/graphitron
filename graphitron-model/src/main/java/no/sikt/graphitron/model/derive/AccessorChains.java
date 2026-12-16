package no.sikt.graphitron.model.derive;

import no.sikt.graphitron.model.tables.CodeClasspathClass;
import no.sikt.graphitron.model.tables.CodeReadSlot;
import org.jooq.Condition;
import org.jooq.Field;

import static no.sikt.graphitron.model.Tables.CODE_CLASSPATH_CLASS;
import static no.sikt.graphitron.model.Tables.CODE_GRAPH_CLASSPATH;
import static no.sikt.graphitron.model.Tables.CODE_READ_SLOT;
import static org.jooq.impl.DSL.coalesce;
import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.select;
import static org.jooq.impl.DSL.selectCount;

/**
 * The one resolver of an accessor chain: a name looked up on a class, one step of a chain of names,
 * finds the member the graph's classpath has for it on that class, and only where it has exactly one.
 * A field's own accessor ({@link AccessorPaths}) is a chain of one, the field's bound name; the chain a
 * {@code @construct} fills a slot with off a service's object ({@link OccurrenceSlotFills}) is the
 * mapping's right-hand side, a name a step. What a step delivers, the class the next name is looked up
 * on, is the member's element class where it delivers a container, else its erased class, else the
 * type it declares.
 */
final class AccessorChains {

    private AccessorChains() {}

    /** One step's aliases: the class as the graph's classpath resolves its name, and the member found on it. */
    record Step(CodeClasspathClass owner, CodeReadSlot member) {

        /** The aliases of step {@code index}, so a chain of several steps joins each under its own name. */
        static Step at(String prefix, int index) {
            return new Step(CODE_CLASSPATH_CLASS.as(prefix + "c" + index), CODE_READ_SLOT.as(prefix + "m" + index));
        }

        /** The class {@code className} names, in the graph's classpath. */
        Condition owns(Field<String> className, String graph) {
            return owner.CLASSPATH_ID.eq(classpathOf(graph)).and(owner.CLASS_NAME.eq(className));
        }

        /**
         * The member {@code name} finds on the step's class, where the class has exactly one member of
         * that name: an overload or a field beside its getter makes the name ambiguous, and it finds none.
         */
        Condition named(Field<String> name) {
            var other = CODE_READ_SLOT.as(member.getName() + "x");
            return member.SOURCE_NAME.eq(owner.SOURCE_NAME).and(member.CLASS_NAME.eq(owner.CLASS_NAME))
                .and(member.SLOT_NAME.eq(name))
                .and(field(selectCount().from(other)
                    .where(other.SOURCE_NAME.eq(owner.SOURCE_NAME), other.CLASS_NAME.eq(owner.CLASS_NAME),
                        other.SLOT_NAME.eq(name))).eq(1));
        }

        /** The class the member delivers, the one the next name is looked up on. */
        Field<String> delivers() {
            return coalesce(member.ELEMENT_CLASS, member.ERASED_CLASS, member.SLOT_TYPE);
        }
    }

    /** The ordered classpath {@code graph} reads, which its classes are keyed by. */
    static Field<String> classpathOf(String graph) {
        return field(select(CODE_GRAPH_CLASSPATH.CLASSPATH_ID)
            .from(CODE_GRAPH_CLASSPATH)
            .where(CODE_GRAPH_CLASSPATH.GRAPH_NAME.eq(graph)));
    }
}
