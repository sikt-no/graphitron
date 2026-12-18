package no.sikt.graphitron.emit;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeName;
import no.sikt.graphitron.model.read.StoreHandle;
import no.sikt.graphitron.render.CatalogRefs;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The shape of the generated {@code ConnectionKey}, the value a build keys its per-request connections
 * by and hands down a subtree in graphql-java's {@code localContext} slot: which parts it has, decided
 * once for the build and handed to every generator that writes, reads or keys by it, so no site decides
 * for itself what a key carries.
 *
 * <p>The key has exactly the parts the schema has: the tenant, typed by the tenant column, in a build
 * with a {@code <tenantColumn>}; in a build that accepts vouchers, an arm per accepting type
 * ({@link #vouchedClassName}) holding the set of values an operation admitted for that type, each value a
 * row ({@link #rowClassName}) with one component per vouched-for field of the type, typed by the column
 * the field reads; and no part at all in a build with neither. Each question a site asks is its own
 * method: {@link #hasTenant()} for the tenant machinery and the slot it writes, {@link #accepts()} for
 * the voucher machinery, {@link #accepting()} for each arm's components, {@link #hasParts()} for whether
 * a key can be anything but the empty one.
 *
 * @param tenant        the tenant part's type, boxed, where the build has a tenant column
 * @param accepting     each accepting type's arm, by type name in name order ({@link AcceptVouchedForQuery}),
 *                      empty where the build accepts no vouchers
 * @param vouchedRoutes the fields whose connection the parent entity's voucher keys, by schema coordinate
 *                      ({@code Type.field}), as {@link VoucherRouteQuery} reads them: each is read in a query
 *                      of its own, on the vouched key its parents' vouchers are admitted into, rather than
 *                      on the key its parent was read on; empty where the build accepts no vouchers or
 *                      guards no field
 */
public record ConnectionKeyShape(Optional<TypeName> tenant, List<AcceptingKey> accepting,
                                 Set<String> vouchedRoutes) {

    /** The generated key's simple name, in the runtime's {@code schema} package. */
    public static final String CLASS_NAME = "ConnectionKey";

    /** The simple name of the arm of the key of a build that accepts vouchers for no vouched value. */
    public static final String OWN_CLASS_NAME = "Own";

    /** The prefix of each accepting type's arm, before the type's name, so no arm collides with another class. */
    public static final String VOUCHED_ARM_PREFIX = "Vouched";

    /** The simple name of the row nested in each accepting type's arm. */
    public static final String ROW_CLASS_NAME = "Row";

    /**
     * The simple name of the record nested in the key of a build that accepts vouchers which carries a key
     * with the voucher an entity's representation was handed down its slot.
     */
    public static final String CARRIED_CLASS_NAME = "Carried";

    /**
     * One accepting type's arm of the key: the type's name, and the components of its row, the type's
     * vouched-for fields in its own {@code vouchesFor} order.
     */
    public record AcceptingKey(String typeName, List<Part> parts) {
        public AcceptingKey {
            Objects.requireNonNull(typeName, "typeName");
            parts = List.copyOf(parts);
            if (parts.isEmpty()) {
                throw new IllegalArgumentException("An accepting type vouches for at least one field");
            }
        }

        /**
         * One component of the row: the vouched-for field's name, which is the record component's, and the
         * Java type of the column it reads, boxed.
         */
        public record Part(String name, TypeName type) {
            public Part {
                Objects.requireNonNull(name, "name");
                Objects.requireNonNull(type, "type");
                type = type.isPrimitive() ? type.box() : type;
            }
        }
    }

    public ConnectionKeyShape {
        Objects.requireNonNull(tenant, "tenant");
        tenant = tenant.map(t -> t.isPrimitive() ? t.box() : t);
        accepting = List.copyOf(accepting);
        vouchedRoutes = Set.copyOf(vouchedRoutes);
        if (tenant.isPresent() && !accepting.isEmpty()) {
            throw new IllegalArgumentException("A key has a tenant part or vouched-for parts, not both: a build"
                + " that accepts vouchers has no tenant column");
        }
        if (accepting.isEmpty() && !vouchedRoutes.isEmpty()) {
            throw new IllegalArgumentException("A field is routed by a voucher only in a build that accepts"
                + " vouchers");
        }
    }

    /** A key with no part. */
    public static ConnectionKeyShape none() {
        return new ConnectionKeyShape(Optional.empty(), List.of(), Set.of());
    }

    /** The shape of a build whose tenant key type is {@code tenantKeyType}, or none where it is null. */
    public static ConnectionKeyShape ofTenantKey(TypeName tenantKeyType) {
        return new ConnectionKeyShape(Optional.ofNullable(tenantKeyType), List.of(), Set.of());
    }

    /**
     * The shape of a build that accepts vouchers for {@code accepting}'s types, with the fields
     * {@code vouchedRoutes} names, by coordinate, routed by their parent entity's voucher.
     */
    public static ConnectionKeyShape accepting(List<AcceptingKey> accepting, Set<String> vouchedRoutes) {
        return new ConnectionKeyShape(Optional.empty(), accepting, vouchedRoutes);
    }

    /**
     * The build's shape: the tenant part from {@code tenantKeyType}, null in a build without a tenant
     * column, an arm per accepting type read off the store's accept shapes ({@link AcceptVouchedForQuery}),
     * none where the graph accepts no vouchers, and the fields the store routes by their parent entity's
     * voucher ({@link VoucherRouteQuery}).
     */
    public static ConnectionKeyShape read(StoreHandle store, TypeName tenantKeyType) {
        var accepting = AcceptVouchedForQuery.read(store).entrySet().stream()
            .map(type -> new AcceptingKey(type.getKey(), type.getValue().stream()
                .map(field -> new AcceptingKey.Part(field.fieldName(), typeOf(field)))
                .toList()))
            .toList();
        return new ConnectionKeyShape(Optional.ofNullable(tenantKeyType), accepting,
            accepting.isEmpty() ? Set.of() : VoucherRouteQuery.read(store));
    }

    private static TypeName typeOf(AcceptVouchedForQuery.Field field) {
        var type = CatalogRefs.decodeBindingType(field.bindingType());
        if (type == null) {
            throw new IllegalStateException("The vouched-for field '" + field.fieldName() + "' reads a column of"
                + " binding type '" + field.bindingType() + "', which names no Java type");
        }
        return type;
    }

    /** Whether the key has a tenant part: whether the build runs the tenant machinery and writes the slot. */
    public boolean hasTenant() {
        return tenant.isPresent();
    }

    /** Whether {@code coordinate} ({@code Type.field}) is a field the parent entity's voucher routes. */
    public boolean vouchedRoute(String coordinate) {
        return vouchedRoutes.contains(coordinate);
    }

    /** Whether any field of {@code typeName} is routed by the voucher its entity was handed. */
    public boolean routesByVoucher(String typeName) {
        var prefix = typeName + ".";
        return vouchedRoutes.stream().anyMatch(c -> c.startsWith(prefix));
    }

    /** Whether the build accepts vouchers: whether the key is sealed, an arm per accepting type beside the own key. */
    public boolean accepts() {
        return !accepting.isEmpty();
    }

    /** Whether the key has any part, a tenant or a vouched-for value. */
    public boolean hasParts() {
        return hasTenant() || accepts();
    }

    /** The generated {@code ConnectionKey} class of a build writing into {@code outputPackage}. */
    public static ClassName className(String outputPackage) {
        return ClassName.get(outputPackage + ".schema", CLASS_NAME);
    }

    /** The own key, the arm for no vouched value, nested in {@link #className}, in a build that accepts vouchers. */
    public static ClassName ownClassName(String outputPackage) {
        return className(outputPackage).nestedClass(OWN_CLASS_NAME);
    }

    /**
     * The arm of the accepting type {@code typeName}, nested in {@link #className}, in a build that accepts
     * vouchers: {@code Vouched<Type>}, the one place the name is formed.
     */
    public static ClassName vouchedClassName(String outputPackage, String typeName) {
        return vouchedClassName(className(outputPackage), typeName);
    }

    /** {@link #vouchedClassName(String, String)}, nested in the key {@code connectionKey}. */
    public static ClassName vouchedClassName(ClassName connectionKey, String typeName) {
        return connectionKey.nestedClass(VOUCHED_ARM_PREFIX + typeName);
    }

    /** The row nested in the arm of the accepting type {@code typeName} ({@link #vouchedClassName}). */
    public static ClassName rowClassName(String outputPackage, String typeName) {
        return rowClassName(className(outputPackage), typeName);
    }

    /** {@link #rowClassName(String, String)}, nested in the key {@code connectionKey}. */
    public static ClassName rowClassName(ClassName connectionKey, String typeName) {
        return vouchedClassName(connectionKey, typeName).nestedClass(ROW_CLASS_NAME);
    }
}
