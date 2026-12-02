package no.sikt.graphitron.roadmap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Keeps every JVM the reactor starts for its tests, and every {@code exec} of {@code java}, on a
 * heap its pom states. Without one a JVM may grow to a quarter of the machine, so its footprint
 * depends on the machine it runs on: several such JVMs at once under {@code -T 1C} exhaust a
 * runner a workstation never strains, and the run that fails is CI's. testing.adoc's build
 * commands say why Maven's own JVM, the invoker's builds and the JVMs a test starts itself keep
 * the default.
 *
 * <p>The rule for test forks has two halves. The structural one is the root pom's surefire and
 * failsafe {@code <argLine>}, which takes its heap from {@value #HEAP_PROPERTY} and which nothing
 * gives a default, so a fork whose module states no heap does not start. This check is the other
 * half, and it keeps the first one whole. Each of its rules judges every candidate, every
 * {@code <argLine>} and every argument list, rather than the one Maven would pick, so no merge
 * order, profile or duplicate declaration can matter to it:
 * <ul>
 *   <li>Every {@code <argLine>} element in a reactor pom, in any form and profiles included,
 *       carries an {@code -Xmx}, since one written anywhere replaces the root's for the forks it
 *       reaches. The {@code argLine} property the coverage profile fills is not one.</li>
 *   <li>The root pom defines {@value #HEAP_PROPERTY} nowhere, its profiles included, and every
 *       {@code <argLine>} it writes takes its heap from that property, last, since the JVM takes
 *       the last {@code -Xmx} it is given. Its surefire and failsafe both carry one.</li>
 *   <li>A surefire or failsafe {@code <configuration>} marked {@code combine.self} writes an
 *       {@code <argLine>} of its own: it drops the inherited one, and a fork with none at all
 *       takes the machine's default.</li>
 *   <li>Every reactor module's parent is the root, so every fork inherits its argLine.</li>
 *   <li>Every {@code exec} execution whose executable is {@code java}, or is not a literal name
 *       of another program, starts each argument list it can receive with {@code -Xmx}: its own
 *       and its plugin's {@code <arguments>} and {@code <commandlineArgs>}. The first argument,
 *       stricter than java, which reads options up to the main class, so the heap has one place.
 *       No profile configures exec-maven-plugin, since a profile's execution joins the main
 *       build's by its id without restating the goal or the executable.</li>
 * </ul>
 */
final class HeapPinCheck {

    /** The property each module states its test forks' heap in, and the root's argLine reads. */
    static final String HEAP_PROPERTY = "graphitron.test.heap";

    private static final String ROOT_HEAP = "-Xmx${" + HEAP_PROPERTY + "}";

    private static final Pattern XML_COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern PROPERTIES = Pattern.compile("<properties>.*?</properties>", Pattern.DOTALL);
    private static final Pattern PROFILES = Pattern.compile("<profiles>.*?</profiles>", Pattern.DOTALL);
    private static final Pattern PROFILE = Pattern.compile("<profile>(.*?)</profile>", Pattern.DOTALL);
    private static final Pattern PARENT = Pattern.compile("<parent>(.*?)</parent>", Pattern.DOTALL);
    /** One {@code <plugin>} block. The pom schema does not nest them, so non-greedy is exact. */
    private static final Pattern PLUGIN_BLOCK = Pattern.compile("<plugin>(.*?)</plugin>", Pattern.DOTALL);
    private static final Pattern EXECUTIONS = Pattern.compile("<executions>.*?</executions>", Pattern.DOTALL);
    /** One {@code <execution>} block of a plugin; executions do not nest. */
    private static final Pattern EXECUTION_BLOCK = Pattern.compile("<execution>(.*?)</execution>", Pattern.DOTALL);
    /** An {@code <argLine>} with content, attributes allowed. */
    private static final Pattern ARG_LINE = Pattern.compile("<argLine\\b[^>]*(?<!/)>(.*?)</argLine>", Pattern.DOTALL);
    /** An {@code <argLine/>}, which states an empty argLine. */
    private static final Pattern EMPTY_ARG_LINE = Pattern.compile("<argLine\\b[^>]*/>");
    private static final Pattern COMBINE_SELF_CONFIGURATION =
        Pattern.compile("<configuration\\b[^>]*\\bcombine\\.self\\b[^>]*>(.*?)</configuration>", Pattern.DOTALL);
    private static final Pattern HEAP = Pattern.compile("(?:^|\\s)(-Xmx\\S+)");
    private static final Pattern HEAP_PROPERTY_ELEMENT = Pattern.compile("<" + Pattern.quote(HEAP_PROPERTY) + "\\b");
    private static final Pattern GOAL = Pattern.compile("<goal>\\s*(.*?)\\s*</goal>", Pattern.DOTALL);
    private static final Pattern EXECUTABLE = Pattern.compile("<executable>\\s*(.*?)\\s*</executable>", Pattern.DOTALL);
    private static final Pattern ARGUMENTS = Pattern.compile("<arguments>(.*?)</arguments>", Pattern.DOTALL);
    /** The first element of an {@code <arguments>} list: an {@code <argument>}, or a {@code <classpath/>} and the like. */
    private static final Pattern FIRST_ELEMENT = Pattern.compile("\\s*<(\\w+)\\b[^>]*?(?:/>|>\\s*(.*?)\\s*</\\1>)", Pattern.DOTALL);
    private static final Pattern COMMANDLINE_ARGS = Pattern.compile("<commandlineArgs>(.*?)</commandlineArgs>", Pattern.DOTALL);
    private static final Pattern ID = Pattern.compile("<id>\\s*(.*?)\\s*</id>", Pattern.DOTALL);
    private static final Pattern ARTIFACT_ID = Pattern.compile("<artifactId>\\s*(.*?)\\s*</artifactId>", Pattern.DOTALL);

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
        List<String> problems = new ArrayList<>(checkRoot(rootXml));
        String rootArtifactId = artifactId(rootXml);
        for (String module : ModuleEnumerationCheck.declaredModules(rootXml)) {
            Path pom = root.resolve(module).resolve("pom.xml");
            if (!Files.isRegularFile(pom)) {
                problems.add(module + ": declared in the reactor but has no pom.xml");
                continue;
            }
            problems.addAll(checkModule(module, Files.readString(pom), rootArtifactId));
        }
        if (problems.isEmpty()) {
            System.out.println("check-heap-pins: every test fork takes its module's heap, and every exec of java"
                + " states its own.");
            return 0;
        }
        System.err.println("check-heap-pins: " + problems.size() + " way(s) for a JVM to start with no heap of its"
            + " own. A module states its tests' heap as " + HEAP_PROPERTY + ", sized from a recorded build"
            + " (testing.adoc, build commands).");
        for (String p : problems) {
            System.err.println("  " + p);
        }
        throw new BuildFailure("a JVM the build starts could take the machine's default heap");
    }

    /** The root pom's problems: those of any pom, and the root argLine's own rule. */
    static List<String> checkRoot(String pomXml) {
        String text = XML_COMMENT.matcher(pomXml).replaceAll("");
        List<String> problems = checkAnyPom("(root pom)", text);
        if (HEAP_PROPERTY_ELEMENT.matcher(text).find()) {
            problems.add("(root pom): defines " + HEAP_PROPERTY + ". A default there starts every fork whose module"
                + " states no heap on it instead of refusing the fork, so the property is each module's alone");
        }
        Matcher argLine = ARG_LINE.matcher(PROPERTIES.matcher(text).replaceAll(""));
        while (argLine.find()) {
            List<String> heaps = heaps(argLine.group(1));
            if (!heaps.isEmpty() && !heaps.getLast().equals(ROOT_HEAP)) {
                problems.add("(root pom): the <argLine> " + argLine.group(1).strip() + " ends its heap with "
                    + heaps.getLast() + ", not " + ROOT_HEAP + ". An argLine the root writes reaches every module"
                    + " that writes none, so it takes the heap each module states");
            }
        }
        String build = PROFILES.matcher(text).replaceAll("");
        for (String plugin : List.of("maven-surefire-plugin", "maven-failsafe-plugin")) {
            boolean configured = false;
            Matcher block = PLUGIN_BLOCK.matcher(build);
            while (block.find()) {
                configured |= isPlugin(block.group(1), plugin)
                    && ARG_LINE.matcher(EXECUTIONS.matcher(block.group(1)).replaceAll("")).find();
            }
            if (!configured) {
                problems.add("(root pom): its " + plugin + " sets no <argLine>, so a fork whose module states no heap"
                    + " starts on the machine's default instead of refusing to start");
            }
        }
        return problems;
    }

    /** A module pom's problems: those of any pom, and that its parent is the root. */
    static List<String> checkModule(String module, String pomXml, String rootArtifactId) {
        String text = XML_COMMENT.matcher(pomXml).replaceAll("");
        List<String> problems = checkAnyPom(module, text);
        String parent = first(ARTIFACT_ID, first(PARENT, text, ""), null);
        if (!rootArtifactId.equals(parent)) {
            problems.add(module + ": its parent is " + (parent == null ? "none" : parent) + ", not the reactor root "
                + rootArtifactId + ", so its forks do not inherit the root's argLine and the heap it requires");
        }
        return problems;
    }

    /** The rules every pom answers to, on its text with comments stripped. */
    private static List<String> checkAnyPom(String name, String text) {
        List<String> problems = new ArrayList<>();
        String elements = PROPERTIES.matcher(text).replaceAll("");
        Matcher argLine = ARG_LINE.matcher(elements);
        while (argLine.find()) {
            if (heaps(argLine.group(1)).isEmpty()) {
                problems.add(name + ": the <argLine> " + argLine.group(1).strip() + " states no -Xmx, and it replaces"
                    + " the root's for every fork it reaches");
            }
        }
        if (EMPTY_ARG_LINE.matcher(elements).find()) {
            problems.add(name + ": an empty <argLine/> replaces the root's argLine and its heap with nothing");
        }
        Matcher plugin = PLUGIN_BLOCK.matcher(text);
        while (plugin.find()) {
            String block = plugin.group(1);
            if (isPlugin(block, "maven-surefire-plugin") || isPlugin(block, "maven-failsafe-plugin")) {
                Matcher override = COMBINE_SELF_CONFIGURATION.matcher(block);
                while (override.find()) {
                    if (!ARG_LINE.matcher(override.group(1)).find()) {
                        problems.add(name + ": a combine.self <configuration> drops the root's argLine and writes"
                            + " none of its own, so its forks take the machine's default heap");
                    }
                }
            }
        }
        Matcher profile = PROFILE.matcher(text);
        while (profile.find()) {
            Matcher block = PLUGIN_BLOCK.matcher(profile.group(1));
            while (block.find()) {
                if (isPlugin(block.group(1), "exec-maven-plugin")) {
                    problems.add(name + ": profile " + first(ID, profile.group(1), "(no id)") + " configures"
                        + " exec-maven-plugin. Its executions join the main build's by id, without restating"
                        + " the goal or the executable, so configure exec in the main build");
                }
            }
        }
        Matcher block = PLUGIN_BLOCK.matcher(PROFILES.matcher(text).replaceAll(""));
        while (block.find()) {
            if (isPlugin(block.group(1), "exec-maven-plugin")) {
                checkExec(name, block.group(1), problems);
            }
        }
        return problems;
    }

    /** One exec-maven-plugin block of a main build. */
    private static void checkExec(String name, String block, List<String> problems) {
        String pluginLevel = EXECUTIONS.matcher(block).replaceAll("");
        Matcher execution = EXECUTION_BLOCK.matcher(block);
        while (execution.find()) {
            String body = execution.group(1);
            // exec:java runs in Maven's own JVM, and an execution naming no goal is bound to nothing.
            if (!goals(body).contains("exec")) {
                continue;
            }
            String executable = first(EXECUTABLE, body, first(EXECUTABLE, pluginLevel, null));
            if (namesAnotherProgram(executable)) {
                continue;
            }
            String scope = body + "\n" + pluginLevel;
            int lists = 0;
            boolean leads = true;
            Matcher arguments = ARGUMENTS.matcher(scope);
            while (arguments.find()) {
                lists++;
                leads &= argumentsLeadWithHeap(arguments.group(1));
            }
            Matcher commandline = COMMANDLINE_ARGS.matcher(scope);
            while (commandline.find()) {
                lists++;
                leads &= startsWithHeap(commandline.group(1).strip().split("\\s+")[0]);
            }
            if (lists == 0 || !leads) {
                problems.add(name + ": the exec execution " + first(ID, body, "(no id)") + " launches "
                    + (executable == null ? "${exec.executable}" : executable) + " with an argument list that"
                    + " does not start with -Xmx");
            }
        }
    }

    /** Whether an exec executable is literally another program; a property may name java, so it is not. */
    static boolean namesAnotherProgram(String executable) {
        if (executable == null) {
            return false;
        }
        int cut = Math.max(Math.max(executable.lastIndexOf('/'), executable.lastIndexOf('\\')), executable.lastIndexOf('}'));
        String program = executable.substring(cut + 1).strip();
        return !program.isEmpty() && !program.equals("java") && !program.equals("java.exe");
    }

    private static boolean argumentsLeadWithHeap(String arguments) {
        Matcher first = FIRST_ELEMENT.matcher(arguments);
        return first.lookingAt() && first.group(1).equals("argument") && startsWithHeap(first.group(2));
    }

    private static boolean startsWithHeap(String argument) {
        return argument != null && argument.startsWith("-Xmx") && argument.length() > "-Xmx".length();
    }

    /** The -Xmx tokens of an argLine, in order. */
    private static List<String> heaps(String argLine) {
        List<String> heaps = new ArrayList<>();
        Matcher heap = HEAP.matcher(argLine);
        while (heap.find()) {
            heaps.add(heap.group(1));
        }
        return heaps;
    }

    private static List<String> goals(String execution) {
        List<String> goals = new ArrayList<>();
        Matcher goal = GOAL.matcher(execution);
        while (goal.find()) {
            goals.add(goal.group(1));
        }
        return goals;
    }

    private static boolean isPlugin(String block, String artifactId) {
        return block.contains("<artifactId>" + artifactId + "</artifactId>");
    }

    /** A pom's own artifactId, the one outside its {@code <parent>}. */
    static String artifactId(String pomXml) {
        String text = XML_COMMENT.matcher(pomXml).replaceAll("");
        return first(ARTIFACT_ID, PARENT.matcher(text).replaceFirst(""), "");
    }

    private static String first(Pattern pattern, String text, String otherwise) {
        Matcher m = pattern.matcher(text);
        return m.find() ? m.group(1) : otherwise;
    }
}
