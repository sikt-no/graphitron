package no.sikt.graphitron.rewrite.generators;

import com.palantir.javapoet.ClassName;
import no.sikt.graphitron.render.InputBeanFragments;

/**
 * The single home for every private-static helper-method name emitted on one {@code <Type>Fetchers}
 * class. Two prefix namespaces write into that class's method namespace:
 *
 * <ul>
 *   <li>the <b>{@code create*}</b> namespace, a bean class's {@code create<stem>} /
 *       {@code create<stem>List} pair, whose stem is the class's {@link ClassName#simpleName()}.</li>
 *   <li>the <b>{@code decode*}</b> namespace, which is <em>not</em> keyed on a Java class at all:
 *       both its arms are GraphQL type names. The single-type arm names one {@code @node} type
 *       ({@code decode<TypeName>Record} / {@code decode<TypeName>RecordList}; scalar and list
 *       variants share one stem), because a record decode is a function of the node type and two
 *       node types can sit over one table. The container arm names a polymorphic container a
 *       {@code @nodeId(typeName:)} points at a slot, whose helper decodes into whichever member's
 *       record the wire id belongs to. One schema cannot declare a node type and a container under
 *       one name, so the two arms cannot collide.</li>
 * </ul>
 *
 * <p>Every name is a function of its input alone, so {@link #bare} answers every name.
 */
final class FetchersHelperNames implements InputBeanFragments.Names {

    private static final FetchersHelperNames BARE = new FetchersHelperNames();

    private FetchersHelperNames() {}

    /** The resolver, answering every name. */
    static FetchersHelperNames bare() {
        return BARE;
    }

    /** {@code create<Bean>} singular helper name for a bean / {@code @record} POJO class. */
    @Override public String createSingular(ClassName beanClass) {
        return "create" + beanClass.simpleName();
    }

    /** {@code create<Bean>List} plural helper name. */
    @Override public String createPlural(ClassName beanClass) {
        return createSingular(beanClass) + "List";
    }

    /**
     * {@code decode<TypeName>Record} scalar node-ID decode helper name, named from the node type the
     * decode is a function of rather than from the record class of its table: two node types can
     * back one table, and each checks the wire id against its own typeId.
     */
    @Override public String decodeSingular(String typeName) {
        return decodeRecordName(typeName);
    }

    /** {@code decode<TypeName>RecordList} list node-ID decode helper name. */
    @Override public String decodeList(String typeName) {
        return decodeSingular(typeName) + "List";
    }

    /**
     * {@code decode<Container>Record} scalar helper name for a polymorphic container, the helper that
     * reads the wire id's type prefix and decodes into whichever member's record it names.
     */
    @Override public String decodeContainerSingular(String containerName) {
        return decodeRecordName(containerName);
    }

    /** {@code decode<Container>RecordList} list form of the container helper. */
    @Override public String decodeContainerList(String containerName) {
        return decodeContainerSingular(containerName) + "List";
    }

    /**
     * The null-returning per-member helper one container arm calls, named inside the container's own
     * claimed stem rather than in the single-type namespace. Deliberately not
     * {@link #decodeSingular} of the member's own type name: that name is the <em>throwing</em>
     * single-type helper's, and the same class can host both for the same node type, so sharing the
     * name would make one member's arm raise instead of standing aside.
     */
    @Override public String decodeContainerMember(String containerName, String memberTypeName) {
        return decodeContainerSingular(containerName) + memberTypeName;
    }

    /** The one spelling of a {@code decode*} stem: both arms are GraphQL type names. */
    private static String decodeRecordName(String graphqlTypeName) {
        return "decode" + graphqlTypeName + "Record";
    }
}
