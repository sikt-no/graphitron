package no.sikt.graphitron.roadmap;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the heap-pin rules, each with a shape that passes and one that fails: every argLine states
 * a heap; the root's takes it from the module's property, last, and gives it no default; a
 * {@code combine.self} configuration writes its own argLine; every module's parent is the root;
 * every exec of java leads each argument list with its heap, and no profile configures exec.
 */
class HeapPinCheckTest {

    private static final String ROOT_ARG_LINE = "<argLine>@{argLine} ${graphitron.test.jvmArgs} -Xmx${graphitron.test.heap}</argLine>";

    @Test
    void theRootAsItStands_passes() {
        assertThat(HeapPinCheck.checkRoot(root(ROOT_ARG_LINE, ROOT_ARG_LINE, ""))).isEmpty();
    }

    @Test
    void aRootDefaultForTheHeap_fails_inAProfileToo() {
        String defaulted = root(ROOT_ARG_LINE, ROOT_ARG_LINE, "<profiles><profile><id>leaf-coverage</id>"
            + "<properties><graphitron.test.heap>1g</graphitron.test.heap></properties></profile></profiles>");

        assertThat(HeapPinCheck.checkRoot(defaulted)).singleElement().asString().contains("defines graphitron.test.heap");
    }

    @Test
    void aRootArgLineWithALiteralHeap_fails() {
        assertThat(HeapPinCheck.checkRoot(root("<argLine>@{argLine} -Xmx1g</argLine>", ROOT_ARG_LINE, "")))
            .singleElement().asString().contains("-Xmx1g");
    }

    @Test
    void aRootArgLineWhoseLastHeapIsNotTheProperty_fails() {
        String late = "<argLine>@{argLine} -Xmx${graphitron.test.heap} -Xmx1g</argLine>";

        assertThat(HeapPinCheck.checkRoot(root(late, ROOT_ARG_LINE, ""))).hasSize(1);
    }

    @Test
    void aRootDefaultTestExecutionArgLine_isJudgedAsTheRootsOwn() {
        String pom = "<project><artifactId>parent</artifactId><build><pluginManagement><plugins>"
            + "<plugin><artifactId>maven-surefire-plugin</artifactId><configuration>" + ROOT_ARG_LINE + "</configuration>"
            + "<executions><execution><id>default-test</id><configuration>"
            + "<argLine>@{argLine} -XX:+HeapDumpOnOutOfMemoryError</argLine></configuration></execution></executions></plugin>"
            + "<plugin><artifactId>maven-failsafe-plugin</artifactId><configuration>" + ROOT_ARG_LINE + "</configuration></plugin>"
            + "</plugins></pluginManagement></build></project>";

        assertThat(HeapPinCheck.checkRoot(pom)).singleElement().asString().contains("states no -Xmx");
    }

    @Test
    void aRootWithoutTheFailsafeArgLine_fails() {
        assertThat(HeapPinCheck.checkRoot(root(ROOT_ARG_LINE, "", "")))
            .singleElement().asString().contains("maven-failsafe-plugin");
    }

    @Test
    void theArgLinePropertyTheCoverageAgentFills_isNotAnArgLineElement() {
        String pom = root(ROOT_ARG_LINE, ROOT_ARG_LINE, "").replace("<project>", "<project><properties><argLine/></properties>");

        assertThat(HeapPinCheck.checkRoot(pom)).isEmpty();
    }

    @Test
    void aModuleStatingItsHeapAsTheProperty_passes() {
        assertThat(HeapPinCheck.checkModule("m", module("<properties><graphitron.test.heap>2g</graphitron.test.heap></properties>"), "parent"))
            .isEmpty();
    }

    @Test
    void aModuleArgLineWithoutAHeap_fails_whereverItSits() {
        String inAProfile = "<profiles><profile><id>local-db</id><build><plugins><plugin>"
            + "<artifactId>maven-surefire-plugin</artifactId><configuration>"
            + "<argLine combine.self=\"override\">@{argLine} -Dx=y</argLine>"
            + "</configuration></plugin></plugins></build></profile></profiles>";

        assertThat(HeapPinCheck.checkModule("graphitron-lsp", module(inAProfile), "parent"))
            .singleElement().asString().contains("graphitron-lsp").contains("-Dx=y");
    }

    @Test
    void aModuleArgLineWithAHeap_passes_andACommentedOutOneIsNotRead() {
        String pom = module(surefire("<!-- <argLine>@{argLine}</argLine> --><argLine>@{argLine} -Xmx3g</argLine>"));

        assertThat(HeapPinCheck.checkModule("m", pom, "parent")).isEmpty();
    }

    @Test
    void anEmptyArgLine_fails() {
        assertThat(HeapPinCheck.checkModule("m", module(surefire("<argLine/>")), "parent"))
            .singleElement().asString().contains("empty <argLine/>");
    }

    @Test
    void aCombineSelfConfiguration_writesItsOwnArgLine() {
        String bare = "<build><plugins><plugin><artifactId>maven-failsafe-plugin</artifactId><executions><execution>"
            + "<id>it</id><goals><goal>integration-test</goal></goals><configuration combine.self=\"override\">%s"
            + "</configuration></execution></executions></plugin></plugins></build>";

        assertThat(HeapPinCheck.checkModule("m", module(bare.formatted("")), "parent"))
            .singleElement().asString().contains("combine.self");
        assertThat(HeapPinCheck.checkModule("m", module(bare.formatted("<argLine>@{argLine} -Xmx1g</argLine>")), "parent"))
            .isEmpty();
    }

    @Test
    void aModuleWhoseParentIsNotTheRoot_fails() {
        String pom = "<project><parent><artifactId>somewhere-else</artifactId></parent><artifactId>m</artifactId></project>";

        assertThat(HeapPinCheck.checkModule("m", pom, "parent")).singleElement().asString().contains("somewhere-else");
        assertThat(HeapPinCheck.checkModule("m", "<project><artifactId>m</artifactId></project>", "parent")).hasSize(1);
    }

    @Test
    void anExecOfJavaLeadingWithItsHeap_passes() {
        assertThat(HeapPinCheck.checkModule("m", module(exec("${java.home}/bin/java",
            "<arguments><argument>-Xmx1g</argument><argument>-classpath</argument><classpath/></arguments>")), "parent"))
            .isEmpty();
    }

    @Test
    void anExecOfJavaWhoseHeapIsNotFirst_fails() {
        String pom = module(exec("${java.home}/bin/java",
            "<arguments><argument>-classpath</argument><classpath/><argument>-Xmx1g</argument><argument>Main</argument></arguments>"));

        assertThat(HeapPinCheck.checkModule("graphitron", pom, "parent"))
            .singleElement().asString().contains("graphitron").contains("generate-test-schemas");
    }

    @Test
    void everyArgumentListAnExecCanReceive_leadsWithTheHeap() {
        String both = exec("${java.home}/bin/java", "<arguments><argument>-Xmx1g</argument></arguments>"
            + "<commandlineArgs>-classpath %classpath Main</commandlineArgs>");

        assertThat(HeapPinCheck.checkModule("m", module(both), "parent")).hasSize(1);
        assertThat(HeapPinCheck.checkModule("m", module(exec("java", "<commandlineArgs>-Xmx1g -cp x Main</commandlineArgs>")), "parent"))
            .isEmpty();
    }

    @Test
    void anExecutableNamedThroughAProperty_mayBeJava() {
        assertThat(HeapPinCheck.checkModule("m", module(exec("${graphitron.java}", "<arguments><argument>-cp</argument></arguments>")), "parent"))
            .hasSize(1);
        assertThat(HeapPinCheck.checkModule("m", module(exec(null, "<arguments><argument>-cp</argument></arguments>")), "parent"))
            .singleElement().asString().contains("${exec.executable}");
        assertThat(HeapPinCheck.namesAnotherProgram("${java.home}${file.separator}bin${file.separator}java")).isFalse();
    }

    @Test
    void anExecOfAnotherProgram_owesNoHeap_andNeitherDoesExecJava() {
        assertThat(HeapPinCheck.checkModule("m", module(exec("bash", "<arguments><argument>x.sh</argument></arguments>")), "parent"))
            .isEmpty();
        String inProcess = exec(null, "<commandlineArgs>verify roadmap</commandlineArgs>").replace("<goal>exec</goal>", "<goal>java</goal>");
        assertThat(HeapPinCheck.checkModule("m", module(inProcess), "parent")).isEmpty();
        String unbound = exec(null, "<commandlineArgs>${exec.args}</commandlineArgs>").replace("<goals><goal>exec</goal></goals>", "");
        assertThat(HeapPinCheck.checkModule("m", module(unbound), "parent")).isEmpty();
    }

    @Test
    void execInAProfile_fails() {
        String pom = module("<profiles><profile><id>p</id><build><plugins><plugin><artifactId>exec-maven-plugin</artifactId>"
            + "<executions><execution><id>generate-test-schemas</id><configuration><arguments>"
            + "<argument>-Xmx1g</argument></arguments></configuration></execution></executions>"
            + "</plugin></plugins></build></profile></profiles>");

        assertThat(HeapPinCheck.checkModule("m", pom, "parent")).singleElement().asString().contains("profile p");
    }

    @Test
    void theRootsArtifactId_isItsOwnNotItsParents() {
        assertThat(HeapPinCheck.artifactId("<project><parent><artifactId>up</artifactId></parent><artifactId>me</artifactId></project>"))
            .isEqualTo("me");
    }

    /** A root pom whose pluginManagement configures surefire and failsafe with the given argLines. */
    private static String root(String surefireArgLine, String failsafeArgLine, String tail) {
        return "<project><artifactId>parent</artifactId><build><pluginManagement><plugins>"
            + "<plugin><artifactId>maven-surefire-plugin</artifactId><configuration>" + surefireArgLine + "</configuration></plugin>"
            + "<plugin><artifactId>maven-failsafe-plugin</artifactId><configuration>" + failsafeArgLine + "</configuration></plugin>"
            + "</plugins></pluginManagement></build>" + tail + "</project>";
    }

    /** A module pom under the root named {@code parent}. */
    private static String module(String body) {
        return "<project><parent><artifactId>parent</artifactId></parent><artifactId>m</artifactId>" + body + "</project>";
    }

    private static String surefire(String configuration) {
        return "<build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId>"
            + "<configuration>" + configuration + "</configuration></plugin></plugins></build>";
    }

    private static String exec(String executable, String configuration) {
        return "<build><plugins><plugin><artifactId>exec-maven-plugin</artifactId><executions><execution>"
            + "<id>generate-test-schemas</id><phase>generate-test-sources</phase><goals><goal>exec</goal></goals><configuration>"
            + (executable == null ? "" : "<executable>" + executable + "</executable>")
            + configuration + "</configuration></execution></executions></plugin></plugins></build>";
    }
}
