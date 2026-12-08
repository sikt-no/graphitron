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
 * <p>The record has exactly the parts the schema has: the tenant, typed by the tenant column, in a build
 * with a {@code <tenantColumn>}; the set of vouched-for values an operation admitted, in a build that
 * accepts vouchers, each value a row ({@value #VOUCHED_FOR_CLASS_NAME}) with one component per
 * vouched-for field, typed by the column the field reads; and no part at all in a build with neither.
 * Each question a site asks is its own method: {@link #hasTenant()} for the tenant machinery and the slot
 * it writes, {@link #vouchedFor()} for the vouched-for row's components, {@link #hasParts()} for whether a
 * key can be anything but the empty one.
 *
 * @param tenant     the tenant part's type, boxed, where the build has a tenant column
 * @param vouchedFor    the components of a vouched-for row in the {@code vouchesFor} order of the first
 *                      accepting type by name ({@link AcceptVouchedForQuery}), empty where the build
 *                      accepts no vouchers
 * @param vouchedRoutes the fields whose connection the parent entity's voucher keys, by schema coordinate
 *                      ({@code Type.field}), as {@link VoucherRouteQuery} reads them: each is read in a query
 *                      of its own, on the vouched key its parents' vouchers are admitted into, rather than
 *                      on the key its parent was read on; empty where the build accepts no vouchers or
 *                      guards no field
 */
public record ConnectionKeyShape(Optional<TypeName> tenant, List<VouchedForPart> vouchedFor,
                                 Set<String> vouchedRoutes) {

    /** The generated record's simple name, in the runtime's {@code schema} package. */
    public static final String CLASS_NAME = "ConnectionKey";

    /** The simple name of the vouched-for row, a record nested in the key, in a build that accepts vouchers. */
    public static final String VOUCHED_FOR_CLASS_NAME = "VouchedFor";

    /**
     * The simple name of the record nested in the key of a build that accepts vouchers which carries a key
     * with the voucher an entity's representation was handed down its slot.
     */
    public static final String CARRIED_CLASS_NAME = "Carried";

    /**
     * One component of the vouched-for row: the vouched-for field's name, which is the record component's,
     * and the Java type of the column it reads, boxed.
     */
    public record VouchedForPart(String name, TypeName type) {
        public VouchedForPart {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(type, "type");
            type = type.isPrimitive() ? type.box() : type;
        }
    }

    public ConnectionKeyShape {
        Objects.requireNonNull(tenant, "tenant");
        tenant = tenant.map(t -> t.isPrimitive() ? t.box() : t);
        vouchedFor = List.copyOf(vouchedFor);
        vouchedRoutes = Set.copyOf(vouchedRoutes);
        if (tenant.isPresent() && !vouchedFor.isEmpty()) {
            throw new IllegalArgumentException("A key has a tenant part or vouched-for parts, not both: a build"
                + " that accepts vouchers has no tenant column");
        }
        if (vouchedFor.isEmpty() && !vouchedRoutes.isEmpty()) {
            throw new IllegalArgumentException("A field is routed by a voucher only in a build that accepts"
                + " vouchers");
        }
    }

    /** A shape with {@code tenant} and {@code vouchedFor} and no field routed by a voucher. */
    public ConnectionKeyShape(Optional<TypeName> tenant, List<VouchedForPart> vouchedFor) {
        this(tenant, vouchedFor, Set.of());
    }

    /** A key with no part. */
    public static ConnectionKeyShape none() {
        return new ConnectionKeyShape(Optional.empty(), List.of());
    }

    /** The shape of a build whose tenant key type is {@code tenantKeyType}, or none where it is null. */
    public static ConnectionKeyShape ofTenantKey(TypeName tenantKeyType) {
        return new ConnectionKeyShape(Optional.ofNullable(tenantKeyType), List.of());
    }

    /** The shape of a build that accepts vouchers for values of {@code vouchedFor}'s shape. */
    public static ConnectionKeyShape vouchedFor(List<VouchedForPart> vouchedFor) {
        return new ConnectionKeyShape(Optional.empty(), vouchedFor);
    }

    /**
     * {@link #vouchedFor(List)}, with the fields {@code vouchedRoutes} names, by coordinate, routed by
     * their parent entity's voucher.
     */
    public static ConnectionKeyShape vouchedFor(List<VouchedForPart> vouchedFor, Set<String> vouchedRoutes) {
        return new ConnectionKeyShape(Optional.empty(), vouchedFor, vouchedRoutes);
    }

    /**
     * The build's shape: the tenant part from {@code tenantKeyType}, null in a build without a tenant
     * column, the vouched-for parts read off the store's accepting types ({@link AcceptVouchedForQuery}),
     * none where the graph accepts no vouchers, and the fields the store routes by their parent entity's
     * voucher ({@link VoucherRouteQuery}).
     */
    public static ConnectionKeyShape read(StoreHandle store, TypeName tenantKeyType) {
        var parts = AcceptVouchedForQuery.read(store).stream()
            .map(field -> new VouchedForPart(field.fieldName(), typeOf(field)))
            .toList();
        return new ConnectionKeyShape(Optional.ofNullable(tenantKeyType), parts,
            parts.isEmpty() ? Set.of() : VoucherRouteQuery.read(store));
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

    /** Whether the key has any part, a tenant or a vouched-for value. */
    public boolean hasParts() {
        return hasTenant() || !vouchedFor.isEmpty();
    }

    /** The generated {@code ConnectionKey} class of a build writing into {@code outputPackage}. */
    public static ClassName className(String outputPackage) {
        return ClassName.get(outputPackage + ".schema", CLASS_NAME);
    }

    /** The vouched-for row nested in {@link #className}, in a build that accepts vouchers. */
    public static ClassName vouchedForClassName(String outputPackage) {
        return className(outputPackage).nestedClass(VOUCHED_FOR_CLASS_NAME);
    }
}
