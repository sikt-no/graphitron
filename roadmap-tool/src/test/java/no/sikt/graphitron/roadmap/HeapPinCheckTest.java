package no.sikt.graphitron.roadmap;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the heap-pin contract: a test fork or an exec of java with no -Xmx where the JVM reads it
 * fails, the pinned shapes pass, a module whose surefire is skipped or that has no tests owes no
 * default pin, a pin only a profile states does not count while a profile argLine without one
 * fails, and commented-out XML never counts.
 */
class HeapPinCheckTest {

    @Test
    void testsWithPinnedSurefire_pass() {
        assertThat(HeapPinCheck.checkPom("m", surefire("<argLine>@{argLine} -Xmx2g --enable-native-access=ALL-UNNAMED</argLine>"), true))
            .isEmpty();
    }

    @Test
    void testsWithoutSurefireBlock_failNamingModule() {
        assertThat(HeapPinCheck.checkPom("graphitron-lsp", "<project></project>", true))
            .singleElement().asString().contains("graphitron-lsp").contains("-Xmx");
    }

    @Test
    void argLineWithoutXmx_fails() {
        assertThat(HeapPinCheck.checkPom("m", surefire("<argLine>@{argLine} --enable-native-access=ALL-UNNAMED</argLine>"), true))
            .hasSize(1);
    }

    @Test
    void noTests_oweNoDefaultPin() {
        assertThat(HeapPinCheck.checkPom("m", "<project></project>", false)).isEmpty();
    }

    @Test
    void skippedSurefire_owesNoDefaultPin() {
        assertThat(HeapPinCheck.checkPom("m", surefire("<skipTests>true</skipTests>"), true)).isEmpty();
    }

    @Test
    void commentedOutPin_doesNotCount() {
        assertThat(HeapPinCheck.checkPom("m", surefire("<!-- <argLine>-Xmx1g</argLine> -->"), true)).hasSize(1);
    }

    @Test
    void testGoalExecutionWithoutXmx_fails_evenWithoutTestSources() {
        // A module that runs another module's compiled tests: no src/test/java of its own.
        String pom = "<project><packaging>pom</packaging><build><plugins><plugin>"
            + "<artifactId>maven-surefire-plugin</artifactId><executions><execution><id>runner</id>"
            + "<goals><goal>test</goal></goals><configuration>"
            + "<testClassesDirectory>../x/target/test-classes</testClassesDirectory>"
            + "<argLine>@{argLine}</argLine></configuration></execution></executions>"
            + "</plugin></plugins></build></project>";

        assertThat(HeapPinCheck.checkPom("x-tests", pom, false))
            .singleElement().asString().contains("runner");
    }

    @Test
    void defaultTestExecution_configuresTheDefaultFork() {
        String plugin = "<project><build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId>"
            + "<configuration><argLine>@{argLine} -Xmx2g</argLine></configuration>"
            + "<executions><execution><id>default-test</id><configuration>%s</configuration></execution>"
            + "</executions></plugin></plugins></build></project>";

        assertThat(HeapPinCheck.checkPom("m", plugin.formatted("<argLine>@{argLine}</argLine>"), true)).hasSize(1);
        assertThat(HeapPinCheck.checkPom("m", plugin.formatted("<argLine>@{argLine} -Xmx1g</argLine>"), true)).isEmpty();
        assertThat(HeapPinCheck.checkPom("m", plugin.formatted("<skip>true</skip>"), true)).isEmpty();
    }

    @Test
    void pinOnlyInAProfile_doesNotCount() {
        String pom = "<project><profiles><profile><id>local-db</id><build><plugins><plugin>"
            + "<artifactId>maven-surefire-plugin</artifactId>"
            + "<configuration><argLine>@{argLine} -Xmx2g</argLine></configuration>"
            + "</plugin></plugins></build></profile></profiles></project>";

        assertThat(HeapPinCheck.checkPom("m", pom, true)).hasSize(1);
    }

    @Test
    void profileArgLineWithoutXmx_fails() {
        String pom = "<project><build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId>"
            + "<configuration><argLine>@{argLine} -Xmx4g</argLine></configuration></plugin></plugins></build>"
            + "<profiles><profile><id>local-db</id><build><plugins><plugin>"
            + "<artifactId>maven-surefire-plugin</artifactId>"
            + "<configuration><argLine>@{argLine} -Dsome.flag=true</argLine></configuration>"
            + "</plugin></plugins></build></profile></profiles></project>";

        assertThat(HeapPinCheck.checkPom("m", pom, true))
            .singleElement().asString().contains("local-db");
    }

    @Test
    void profileSettingOnlyProperties_passes() {
        String pom = "<project><build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId>"
            + "<configuration><argLine>@{argLine} -Xmx2g</argLine></configuration></plugin></plugins></build>"
            + "<profiles><profile><id>local-db</id><build><plugins><plugin>"
            + "<artifactId>maven-surefire-plugin</artifactId><configuration><systemPropertyVariables>"
            + "<test.db.url>x</test.db.url></systemPropertyVariables></configuration>"
            + "</plugin></plugins></build></profile></profiles></project>";

        assertThat(HeapPinCheck.checkPom("m", pom, true)).isEmpty();
    }

    @Test
    void failsafeWithoutXmx_fails() {
        String pom = "<project><build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId>"
            + "<configuration><argLine>@{argLine} -Xmx2g</argLine></configuration></plugin>"
            + "<plugin><artifactId>maven-failsafe-plugin</artifactId><executions><execution><id>it</id>"
            + "<goals><goal>integration-test</goal><goal>verify</goal></goals></execution></executions>"
            + "</plugin></plugins></build></project>";

        assertThat(HeapPinCheck.checkPom("m", pom, true))
            .singleElement().asString().contains("failsafe");
    }

    @Test
    void execJavaWithoutXmx_failsNamingExecution() {
        assertThat(HeapPinCheck.checkPom("graphitron", exec("${java.home}/bin/java", "<argument>-classpath</argument><argument>x</argument>"), false))
            .singleElement().asString().contains("graphitron").contains("generate-test-schemas");
    }

    @Test
    void execJavaWithXmx_passes() {
        assertThat(HeapPinCheck.checkPom("m", exec("${java.home}/bin/java", "<argument>-Xmx1g</argument><argument>-classpath</argument>"), false))
            .isEmpty();
    }

    @Test
    void execOfBareJava_isJava() {
        assertThat(HeapPinCheck.checkPom("m", exec("java", "<argument>-classpath</argument>"), false)).hasSize(1);
    }

    @Test
    void xmxAfterTheMainClass_isTheProgramsAndDoesNotCount() {
        assertThat(HeapPinCheck.checkPom("m", exec("java", "<argument>-classpath</argument><argument>cp</argument>"
            + "<argument>no.example.Main</argument><argument>-Xmx1g</argument>"), false)).hasSize(1);
        assertThat(HeapPinCheck.xmxBeforeMain(List.of("-Dx=y", "-Xmx1g", "-cp", "cp", "Main"))).isTrue();
    }

    @Test
    void execConfiguredAtPluginLevel_isJudged() {
        String pom = "<project><build><plugins><plugin><artifactId>exec-maven-plugin</artifactId>"
            + "<configuration><executable>${java.home}/bin/java</executable>"
            + "<arguments><argument>-classpath</argument></arguments></configuration>"
            + "<executions><execution><id>x</id><phase>generate-sources</phase><goals><goal>exec</goal></goals>"
            + "</execution></executions></plugin></plugins></build></project>";

        assertThat(HeapPinCheck.checkPom("m", pom, false)).singleElement().asString().contains("x");
    }

    @Test
    void profileGivingAJavaExecutionArgumentsWithoutXmx_fails() {
        String pom = "<project>" + body(exec("${java.home}/bin/java", "<argument>-Xmx1g</argument><argument>-classpath</argument>"))
            + "<profiles><profile><id>p</id><build><plugins><plugin><artifactId>exec-maven-plugin</artifactId>"
            + "<executions><execution><id>generate-test-schemas</id><configuration><arguments>"
            + "<argument>-classpath</argument></arguments></configuration></execution></executions>"
            + "</plugin></plugins></build></profile></profiles></project>";

        assertThat(HeapPinCheck.checkPom("m", pom, false)).singleElement().asString().contains("profile p");
    }

    @Test
    void execOfAnotherProgram_owesNoPin() {
        assertThat(HeapPinCheck.checkPom("m", exec("bash", ""), false)).isEmpty();
    }

    private static String surefire(String configuration) {
        return "<project><build><plugins><plugin>"
            + "<artifactId>maven-surefire-plugin</artifactId>"
            + "<configuration>" + configuration + "</configuration>"
            + "</plugin></plugins></build></project>";
    }

    private static String exec(String executable, String arguments) {
        return "<project><build><plugins><plugin>"
            + "<artifactId>exec-maven-plugin</artifactId><executions><execution>"
            + "<id>generate-test-schemas</id><configuration>"
            + "<executable>" + executable + "</executable>"
            + "<arguments>" + arguments + "</arguments>"
            + "</configuration></execution></executions></plugin></plugins></build></project>";
    }

    /** The {@code <build>} of a pom {@link #exec} wrote. */
    private static String body(String pom) {
        return pom.substring("<project>".length(), pom.length() - "</project>".length());
    }
}
