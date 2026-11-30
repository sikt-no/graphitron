package no.sikt.graphitron.rewrite.test.harness;

import org.jooq.Catalog;
import org.jooq.Table;
import org.junit.jupiter.api.Test;
import org.junit.platform.launcher.LauncherSessionListener;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fixture catalogs, initialized first through their {@code DefaultCatalog}, are whole whichever
 * of their classes a test touches next. One case reads them as any test in this module does, through
 * a static field of its own class; the others read them through a class loader of their own, so their
 * classes start uninitialized, as they do in a fresh test JVM.
 */
class FixtureCatalogFirstTest {

    private static final String COMBINED = "no.sikt.graphitron.rewrite.test.jooq";
    private static final String SINGLE_SCHEMA = "no.sikt.graphitron.rewrite.singleschemafixture";

    /**
     * Read in this class's static initializer, which runs before its first case and before anything
     * else in this module's tests touches the catalog: the end of the cycle that leaves a schema field
     * unset when it is entered first.
     */
    private static final Table<?> FILM = no.sikt.graphitron.rewrite.test.jooq.public_.Tables.FILM;

    @Test
    void theLauncherRanThePinBeforeThisClassReadTables() throws Exception {
        assertThat(FILM).isNotNull();
        assertThat(unsetSchemaFields(FixtureCatalogFirstTest.class.getClassLoader(), COMBINED))
            .as("this class read Tables first, so the pin did not run before it")
            .isEmpty();
    }

    @Test
    void tablesFirstWithoutThePinLeavesASchemaFieldUnset() throws Exception {
        var loader = new FreshCatalogLoader();
        Class.forName(COMBINED + ".public_.Tables", true, loader);
        assertThat(unsetSchemaFields(loader, COMBINED))
            .as("the cycle the pin exists for; when this comes back empty the catalog has none, and the pin can go")
            .isNotEmpty();
    }

    @Test
    void tablesFirstAfterThePinFindsEverySchemaFieldSet() throws Exception {
        var loader = new FreshCatalogLoader();
        var initialize = loader.loadClass(FixtureCatalogFirst.class.getName()).getDeclaredMethod("initialize");
        initialize.setAccessible(true);
        initialize.invoke(null);
        Class.forName(COMBINED + ".public_.Tables", true, loader);
        assertThat(unsetSchemaFields(loader, COMBINED)).isEmpty();
        assertThat(unsetSchemaFields(loader, SINGLE_SCHEMA)).isEmpty();
    }

    @Test
    void thePinIsRegisteredWithTheJUnitPlatform() {
        assertThat(ServiceLoader.load(LauncherSessionListener.class).stream().map(ServiceLoader.Provider::type))
            .contains(FixtureCatalogFirst.class);
    }

    /** Every schema instance field a catalog's schemas left null, as {@code Schema.FIELD}. */
    private static List<String> unsetSchemaFields(ClassLoader loader, String catalogPackage) throws ReflectiveOperationException {
        var catalog = (Catalog) Class.forName(catalogPackage + ".DefaultCatalog", true, loader)
            .getField("DEFAULT_CATALOG").get(null);
        var unset = new ArrayList<String>();
        for (var schema : catalog.getSchemas()) {
            for (Field field : schema.getClass().getFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && field.get(schema) == null) {
                    unset.add(schema.getClass().getSimpleName() + "." + field.getName());
                }
            }
        }
        return unset;
    }

    /**
     * Defines the catalogs' classes, and the pin that names them, itself, so they start uninitialized
     * and the pin reaches this loader's copies; jOOQ and everything else come from the parent.
     */
    private static final class FreshCatalogLoader extends ClassLoader {

        FreshCatalogLoader() {
            super(FixtureCatalogFirstTest.class.getClassLoader());
        }

        private static boolean ownedHere(String name) {
            return name.startsWith(COMBINED + ".") || name.startsWith(SINGLE_SCHEMA + ".")
                || name.equals(FixtureCatalogFirst.class.getName());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!ownedHere(name)) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                var loaded = findLoadedClass(name);
                if (loaded == null) {
                    try (var in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                        if (in == null) {
                            throw new ClassNotFoundException(name);
                        }
                        var bytes = in.readAllBytes();
                        loaded = defineClass(name, bytes, 0, bytes.length);
                    } catch (IOException e) {
                        throw new ClassNotFoundException(name, e);
                    }
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
        }
    }
}
