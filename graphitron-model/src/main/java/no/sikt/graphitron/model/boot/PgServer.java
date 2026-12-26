package no.sikt.graphitron.model.boot;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Spike: a PostgreSQL server this process starts and stops, over one cluster directory.
 *
 * <p>A cluster holding the empty store is prepared once per schema and kept beside the temporary files;
 * a server starts over a copy of it. In-memory stores share one server for the life of the JVM, each a
 * database of its own copied from the prepared one; a store on disk is a cluster of its own.
 */
final class PgServer {

    static final String DATABASE = "store";
    static final String OWNER = "graphitron";

    private static final Path BIN =
        Path.of(System.getProperty("graphitron.pg.bin", "/usr/lib/postgresql/16/bin"));

    /** The settings every server runs with: nothing in a store outlives being able to rebuild it. */
    private static final List<String> SETTINGS = List.of("fsync=off", "synchronous_commit=off",
        "full_page_writes=off", "wal_level=minimal", "max_wal_senders=0", "autovacuum=off", "jit=off",
        "max_parallel_workers_per_gather=0", "random_page_cost=1.1", "max_connections=500",
        "shared_buffers=" + System.getProperty("graphitron.pg.buffers", "128MB"),
        "max_locks_per_transaction=1024", "default_statistics_target=10", "plan_cache_mode=force_generic_plan", "checkpoint_timeout=1h",
        "max_wal_size=512MB", "listen_addresses=127.0.0.1", "unix_socket_directories=", "logging_collector=off");

    private static PgServer shared;
    private static final AtomicLong DATABASES = new AtomicLong();

    private final Path cluster;
    private final int port;
    private final FileChannel lockFile;

    private PgServer(Path cluster, int port, FileChannel lockFile) {
        this.cluster = cluster;
        this.port = port;
        this.lockFile = lockFile;
    }

    /** What fills a new, empty store database: the schema, its seed and its stamp. */
    interface Preparation {
        void into(Connection connection) throws SQLException;
    }

    // ---- the prepared cluster -----------------------------------------------------------------

    private static synchronized Path prepared(String key, Preparation preparation) {
        Path home = Path.of(System.getProperty("java.io.tmpdir"), "graphitron-pg");
        Path ready = home.resolve(key);
        if (Files.isDirectory(ready)) {
            return ready;
        }
        Path building = home.resolve(key + "-" + UUID.randomUUID());
        try {
            Files.createDirectories(home);
            run(List.of("initdb", "-D", building.toString(), "-A", "trust", "-U", OWNER, "-E", "UTF8",
                "--locale=C", "--no-sync", "--wal-segsize=1", "--no-instructions"));
            var server = start(building, null);
            try {
                try (var c = server.connect("postgres", OWNER); var s = c.createStatement()) {
                    s.execute("create database " + DATABASE);
                }
                try (var c = server.connect(DATABASE, OWNER)) {
                    preparation.into(c);
                }
            } finally {
                server.stop();
            }
            try {
                Files.move(building, ready);
            } catch (IOException another) {
                // Another process prepared it meanwhile.
                delete(building);
            }
            return ready;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (SQLException e) {
            throw new IllegalStateException("could not prepare the store: " + e.getMessage(), e);
        }
    }

    // ---- in-memory stores ---------------------------------------------------------------------

    /** The server every in-memory store of this JVM is a database of. */
    static synchronized PgServer shared(String key, Preparation preparation) {
        if (shared == null) {
            Path from = prepared(key, preparation);
            Path memory = Path.of("/dev/shm");
            Path home = Files.isWritable(memory) ? memory : Path.of(System.getProperty("java.io.tmpdir"));
            Path cluster = home.resolve("graphitron-pg-" + ProcessHandle.current().pid() + "-" + UUID.randomUUID());
            copy(from, cluster);
            var server = start(cluster, null);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.kill();
                delete(cluster);
            }));
            shared = server;
        }
        return shared;
    }

    /** A new database holding the empty store. */
    String create() {
        String name = "store_" + DATABASES.incrementAndGet();
        administer("create database " + name + " template " + DATABASE + " strategy file_copy");
        return name;
    }

    void drop(String database) {
        administer("drop database if exists " + database + " with (force)");
    }

    private synchronized void administer(String sql) {
        try (var c = connect("postgres", OWNER); Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(sql + ": " + e.getMessage(), e);
        }
    }

    // ---- stores on disk -----------------------------------------------------------------------

    /**
     * A server over the store in {@code directory}, copied from the prepared one where there is none.
     * The lock file says which process holds the store, so a server found running once the lock is
     * taken is one a killed process left behind, and is stopped.
     */
    static PgServer on(Path directory, String key, Preparation preparation) {
        FileChannel lockFile = null;
        try {
            lockFile = FileChannel.open(directory.resolve(StoreReaper.DATABASE_FILE), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE);
            FileLock lock;
            try {
                lock = lockFile.tryLock();
            } catch (OverlappingFileLockException e) {
                lock = null;
            }
            if (lock == null) {
                throw new IllegalStateException("another process holds " + directory);
            }
            if (lockFile.size() > 0) {
                throw new IllegalStateException(directory + " holds a lock file this store did not write");
            }
            Path cluster = directory.resolve(DATABASE);
            if (!Files.isDirectory(cluster)) {
                Path copying = directory.resolve(DATABASE + ".new");
                delete(copying);
                copy(prepared(key, preparation), copying);
                Files.move(copying, cluster);
            } else if (Files.exists(cluster.resolve("postmaster.pid"))) {
                new PgServer(cluster, 0, null).kill();
                Files.deleteIfExists(cluster.resolve("postmaster.pid"));
            }
            var server = start(cluster, lockFile);
            // A store nobody closed goes with the process, not after it.
            Runtime.getRuntime().addShutdownHook(new Thread(server::kill));
            return server;
        } catch (IOException | RuntimeException e) {
            if (lockFile != null) {
                try {
                    lockFile.close();
                } catch (IOException ignored) {
                    // Going anyway.
                }
            }
            throw e instanceof RuntimeException r ? r : new UncheckedIOException((IOException) e);
        }
    }

    static boolean exists(Path directory) {
        return Files.isDirectory(directory.resolve(DATABASE));
    }

    // ---- the server ---------------------------------------------------------------------------

    private static PgServer start(Path cluster, FileChannel lockFile) {
        int port = freePort();
        var options = new StringBuilder("-p " + port);
        for (String setting : SETTINGS) {
            options.append(" -c ").append(setting);
        }
        options.append(' ').append(System.getProperty("graphitron.pg.extra", ""));
        run(List.of("pg_ctl", "-D", cluster.toString(), "-w", "-s", "-l", cluster.resolve("server.log").toString(),
            "-o", options.toString(), "start"));
        return new PgServer(cluster, port, lockFile);
    }

    void stop() {
        halt("fast");
        if (lockFile != null) {
            try {
                lockFile.close();
            } catch (IOException e) {
                // Released with the process.
            }
        }
    }

    private void kill() {
        halt("immediate");
    }

    private void halt(String mode) {
        try {
            run(List.of("pg_ctl", "-D", cluster.toString(), "-w", "-s", "-m", mode, "stop"));
        } catch (IllegalStateException e) {
            // No server to stop.
        }
    }

    String url(String database) {
        return "jdbc:postgresql://127.0.0.1:" + port + "/" + database;
    }

    Connection connect(String database, String user) throws SQLException {
        return open(url(database), user);
    }

    static Connection open(String url, String user) throws SQLException {
        var properties = new Properties();
        properties.setProperty("user", user);
        properties.setProperty("sslmode", "disable");
        properties.setProperty("gssEncMode", "disable");
        properties.setProperty("prepareThreshold", System.getProperty("graphitron.pg.prepareThreshold", "1"));
        properties.setProperty("preparedStatementCacheQueries", System.getProperty("graphitron.pg.cached", "20000"));
        properties.setProperty("preparedStatementCacheSizeMiB", System.getProperty("graphitron.pg.cachedMiB", "1024"));
        properties.setProperty("options", "-c search_path=public,pg_catalog -c client_min_messages=warning -c lock_timeout="
            + (url.endsWith("/" + DATABASE) ? "10" : "2000")
            + System.getProperty("graphitron.pg.session", ""));
        return DriverManager.getConnection(url, properties);
    }

    // ---- processes and files ------------------------------------------------------------------

    private static final boolean ROOT = "root".equals(System.getProperty("user.name"));

    private static void run(List<String> command) {
        var line = new ArrayList<String>();
        if (ROOT) {
            // The server refuses to run as root; in a namespace of its own it is not.
            line.addAll(List.of("unshare", "-U"));
        }
        line.add(BIN.resolve(command.getFirst()).toString());
        line.addAll(command.subList(1, command.size()));
        try {
            Path output = Files.createTempFile("graphitron-pg", ".out");
            try {
                var process = new ProcessBuilder(line).redirectErrorStream(true).redirectOutput(output.toFile()).start();
                process.getOutputStream().close();
                if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
                    throw new IllegalStateException(command + ": " + Files.readString(output));
                }
            } finally {
                Files.deleteIfExists(output);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static int freePort() {
        try (var socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void copy(Path from, Path to) {
        try (var files = Files.walk(from)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                Path target = to.resolve(from.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectory(target, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                        java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")));
                } else {
                    Files.copy(file, target);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void delete(Path directory) {
        if (!Files.exists(directory)) {
            return;
        }
        try {
            Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path visited, IOException e) throws IOException {
                    Files.deleteIfExists(visited);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            // Left for the system's own cleaning.
        }
    }
}
