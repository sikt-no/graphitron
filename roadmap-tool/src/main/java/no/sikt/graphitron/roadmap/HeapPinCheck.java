package no.sikt.graphitron.roadmap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fails the build when a JVM the reactor starts for its tests, or launches through {@code exec},
 * sets no heap. Without one the JVM may take a quarter of the machine, so its footprint depends on
 * the machine it runs on: several such JVMs at once under {@code -T 1C} exhaust a runner a
 * workstation never strains, and the run that fails is CI's. testing.adoc's build commands list
 * the heap every pinned JVM has, and why Maven's own JVM, the invoker's builds and the JVMs a test
 * starts itself keep the default.
 *
 * <p>What owes a pin, read off the pom with comments stripped:
 * <ul>
 *   <li>A surefire fork: the default execution where the module has {@code src/test/java} and its
 *       surefire is not skipped, and any surefire execution bound to the {@code test} goal, as a
 *       module that runs another module's compiled tests binds one. The {@code <argLine>} that
 *       fork takes, the execution's own or else the plugin's, carries an {@code -Xmx}; the default
 *       fork's execution is {@code default-test}, where a pom declares it.</li>
 *   <li>A failsafe fork, from any failsafe execution, the same way.</li>
 *   <li>An {@code exec} execution whose executable, its own or else the plugin's, is {@code java}:
 *       an {@code -Xmx} among the arguments ahead of the classpath, the jar or the main class,
 *       where the JVM reads it rather than the program.</li>
 * </ul>
 * The main build is judged with its profiles removed, so a pin only a profile states does not
 * count. A profile is judged on its own: an {@code <argLine>} it sets replaces the main build's
 * while it is active, so it carries its own {@code -Xmx}, and so do the arguments it gives an
 * {@code exec} execution of {@code java}. The root pom is walked too, since every module inherits
 * the executions its build binds.
 */
final class HeapPinCheck {

    private static final Pattern XML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern PROFILES = Pattern.compile("<profiles>.*?</profiles>", Pattern.DOTALL);
    private static final Pattern PROFILE = Pattern.compile("<profile>(.*?)</profile>", Pattern.DOTALL);
    /** One {@code <plugin>} block. The pom schema does not nest them, so non-greedy is exact. */
    private static final Pattern PLUGIN_BLOCK = Pattern.compile("<plugin>(.*?)</plugin>", Pattern.DOTALL);
    private static final Pattern EXECUTIONS = Pattern.compile("<executions>.*?</executions>", Pattern.DOTALL);
    /** One {@code <execution>} block of a plugin; executions do not nest. */
    private static final Pattern EXECUTION_BLOCK = Pattern.compile("<execution>(.*?)</execution>", Pattern.DOTALL);
    private static final Pattern ARG_LINE = Pattern.compile("<argLine>\\s*(.*?)\\s*</argLine>", Pattern.DOTALL);
    private static final Pattern ARGUMENTS = Pattern.compile("<arguments>(.*?)</arguments>", Pattern.DOTALL);
    private static final Pattern ARGUMENT = Pattern.compile("<argument>\\s*(.*?)\\s*</argument>", Pattern.DOTALL);
    private static final Pattern COMMANDLINE_ARGS = Pattern.compile("<commandlineArgs>\\s*(.*?)\\s*</commandlineArgs>", Pattern.DOTALL);
    private static final Pattern EXECUTABLE = Pattern.compile("<executable>\\s*(.*?)\\s*</executable>", Pattern.DOTALL);
    private static final Pattern ID = Pattern.compile("<id>\\s*(.*?)\\s*</id>", Pattern.DOTALL);
    private static final Pattern TEST_GOAL = Pattern.compile("<goal>\\s*test\\s*</goal>");
    private static final Pattern SKIPPED = Pattern.compile("<(skipTests|skip)>\\s*true\\s*</\\1>");
    private static final Pattern XMX = Pattern.compile("(^|\\s)-Xmx\\S+");
    /** The arguments after which java reads no more options of its own. */
    private static final Set<String> CLASSPATH_OR_MAIN = Set.of("-classpath", "-cp", "--class-path", "-jar", "--module", "-m");

    private HeapPinCheck() {}

    static int run(List<String> args) throws IOException {
        if (args.size() != 1) {
            System.err.println("usage: check-heap-pins <repo-root>");
            return 64;
        }
        Path root = Path.of(args.get(0)).toAbsolutePath().normalize();
        Path rootPom = root.resolve("pom.xml");
        if (!Files.isRegularFile(rootPom)) {
            System.err.println("check-heap-pins: no pom.xml under " + root);
            throw new BuildFailure("reactor pom.xml not found");
        }
        String rootXml = Files.readString(rootPom);
        // The root pom joins the walk: an execution its build binds is inherited by every module.
        List<String> problems = new ArrayList<>(checkPom("(root pom)", rootXml, false));
        for (String module : ModuleEnumerationCheck.declaredModules(rootXml)) {
            Path pom = root.resolve(module).resolve("pom.xml");
            if (!Files.isRegularFile(pom)) {
                problems.add(module + ": declared in the reactor but has no pom.xml");
                continue;
            }
            boolean hasTestSources = Files.isDirectory(root.resolve(module).resolve("src/test/java"));
            problems.addAll(checkPom(module, Files.readString(pom), hasTestSources));
        }
        if (problems.isEmpty()) {
            System.out.println("check-heap-pins: every test fork and every exec java the reactor"
                + " starts states its heap.");
            return 0;
        }
        System.err.println("check-heap-pins: " + problems.size() + " JVM(s) with no heap. Size each"
            + " from a recorded build and state it in the module's pom (testing.adoc, build commands).");
        for (String p : problems) {
            System.err.println("  " + p);
        }
        throw new BuildFailure("a JVM the build starts sets no heap");
    }

    /** One pom's problems; {@code hasTestSources} is whether the module has a src/test/java. */
    static List<String> checkPom(String module, String pomXml, boolean hasTestSources) {
        String text = XML_COMMENT.matcher(pomXml).replaceAll("");
        List<String> problems = new ArrayList<>();
        Set<String> javaExecutions = new HashSet<>();
        checkMainBuild(module, PROFILES.matcher(text).replaceAll(""), hasTestSources, problems, javaExecutions);
        Matcher profile = PROFILE.matcher(text);
        while (profile.find()) {
            checkProfile(module, profile.group(1), javaExecutions, problems);
        }
        return problems;
    }

    private static void checkMainBuild(String module, String build, boolean hasTestSources,
                                       List<String> problems, Set<String> javaExecutions) {
        boolean defaultForkPinned = false;
        boolean surefireSkipped = false;
        Matcher plugin = PLUGIN_BLOCK.matcher(build);
        while (plugin.find()) {
            String block = plugin.group(1);
            String pluginLevel = EXECUTIONS.matcher(block).replaceAll("");
            if (isPlugin(block, "maven-surefire-plugin")) {
                String defaultTest = null;
                Matcher execution = EXECUTION_BLOCK.matcher(block);
                while (execution.find()) {
                    String body = execution.group(1);
                    if (id(body).equals("default-test")) {
                        defaultTest = body;
                    } else if (TEST_GOAL.matcher(body).find() && !forkPinned(body, pluginLevel)) {
                        problems.add(module + ": the surefire execution " + id(body)
                            + " runs tests with no -Xmx in the <argLine> its fork takes");
                    }
                }
                // A default-test execution configures the default fork, over the plugin's configuration.
                defaultForkPinned |= defaultTest != null ? forkPinned(defaultTest, pluginLevel) : pinned(argLine(pluginLevel));
                surefireSkipped |= SKIPPED.matcher(pluginLevel).find()
                    || defaultTest != null && SKIPPED.matcher(defaultTest).find();
            }
            if (isPlugin(block, "maven-failsafe-plugin")) {
                forEachExecution(block, execution -> {
                    if (!forkPinned(execution, pluginLevel)) {
                        problems.add(module + ": the failsafe execution " + id(execution)
                            + " forks with no -Xmx in the <argLine> it takes");
                    }
                });
            }
            if (isPlugin(block, "exec-maven-plugin")) {
                forEachExecution(block, execution -> {
                    String executable = first(EXECUTABLE, execution, first(EXECUTABLE, pluginLevel, null));
                    if (!isJava(executable)) {
                        return;
                    }
                    javaExecutions.add(id(execution));
                    if (!execPinned(execution, pluginLevel)) {
                        problems.add(module + ": the exec execution " + id(execution)
                            + " launches java with no -Xmx ahead of its classpath or main class");
                    }
                });
            }
        }
        if (hasTestSources && !surefireSkipped && !defaultForkPinned) {
            problems.add(module + ": has tests, and the surefire <argLine> its fork takes states no -Xmx,"
                + " so the fork may take a quarter of the machine");
        }
    }

    private static void checkProfile(String module, String profile, Set<String> javaExecutions,
                                     List<String> problems) {
        String profileId = first(ID, profile, "(no id)");
        Matcher plugin = PLUGIN_BLOCK.matcher(profile);
        while (plugin.find()) {
            String block = plugin.group(1);
            String pluginLevel = EXECUTIONS.matcher(block).replaceAll("");
            if (isPlugin(block, "maven-surefire-plugin") || isPlugin(block, "maven-failsafe-plugin")) {
                Matcher line = ARG_LINE.matcher(block);
                while (line.find()) {
                    if (!pinned(line.group(1))) {
                        problems.add(module + ": profile " + profileId + " sets an <argLine> with no -Xmx,"
                            + " which replaces the main build's pin while the profile is active");
                    }
                }
            }
            if (isPlugin(block, "exec-maven-plugin")) {
                forEachExecution(block, execution -> {
                    String executable = first(EXECUTABLE, execution, first(EXECUTABLE, pluginLevel, null));
                    boolean java = executable != null ? isJava(executable) : javaExecutions.contains(id(execution));
                    boolean setsArguments = ARGUMENTS.matcher(execution).find() || ARGUMENTS.matcher(pluginLevel).find()
                        || COMMANDLINE_ARGS.matcher(execution).find() || COMMANDLINE_ARGS.matcher(pluginLevel).find();
                    if (java && setsArguments && !execPinned(execution, pluginLevel)) {
                        problems.add(module + ": profile " + profileId + " gives the exec execution " + id(execution)
                            + " arguments with no -Xmx ahead of its classpath or main class");
                    }
                });
            }
        }
    }

    private static boolean isPlugin(String block, String artifactId) {
        return block.contains("<artifactId>" + artifactId + "</artifactId>");
    }

    private static void forEachExecution(String block, java.util.function.Consumer<String> body) {
        Matcher execution = EXECUTION_BLOCK.matcher(block);
        while (execution.find()) {
            body.accept(execution.group(1));
        }
    }

    /** Whether the fork an execution starts takes an argLine with an -Xmx: its own, else the plugin's. */
    private static boolean forkPinned(String execution, String pluginLevel) {
        String own = argLine(execution);
        return pinned(own != null ? own : argLine(pluginLevel));
    }

    /** Whether an exec execution of java passes an -Xmx where java reads it: its own arguments, else the plugin's. */
    private static boolean execPinned(String execution, String pluginLevel) {
        Matcher own = ARGUMENTS.matcher(execution);
        Matcher plugins = ARGUMENTS.matcher(pluginLevel);
        String arguments = own.find() ? own.group(1) : plugins.find() ? plugins.group(1) : null;
        if (arguments != null) {
            List<String> list = new ArrayList<>();
            Matcher argument = ARGUMENT.matcher(arguments);
            while (argument.find()) {
                list.add(argument.group(1));
            }
            return xmxBeforeMain(list);
        }
        String commandline = first(COMMANDLINE_ARGS, execution, first(COMMANDLINE_ARGS, pluginLevel, null));
        return commandline != null && xmxBeforeMain(List.of(commandline.split("\\s+")));
    }

    /** An -Xmx among the options java reads itself, ahead of the classpath, the jar or the main class. */
    static boolean xmxBeforeMain(List<String> arguments) {
        for (String argument : arguments) {
            if (argument.startsWith("-Xmx")) {
                return true;
            }
            if (CLASSPATH_OR_MAIN.contains(argument) || !argument.startsWith("-")) {
                return false;
            }
        }
        return false;
    }

    private static boolean isJava(String executable) {
        if (executable == null) {
            return false;
        }
        String last = executable.substring(Math.max(executable.lastIndexOf('/'), executable.lastIndexOf('\\')) + 1);
        return last.equals("java") || last.equals("java.exe");
    }

    private static String argLine(String text) {
        Matcher line = ARG_LINE.matcher(text);
        return line.find() ? line.group(1) : null;
    }

    private static boolean pinned(String argLine) {
        return argLine != null && XMX.matcher(argLine).find();
    }

    private static String id(String execution) {
        return first(ID, execution, "(no id)");
    }

    private static String first(Pattern pattern, String text, String otherwise) {
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1) : otherwise;
    }
}
