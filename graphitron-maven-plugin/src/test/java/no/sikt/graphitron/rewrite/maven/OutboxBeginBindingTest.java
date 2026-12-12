package no.sikt.graphitron.rewrite.maven;

import org.codehaus.plexus.component.configurator.BasicComponentConfigurator;
import org.codehaus.plexus.component.configurator.expression.DefaultExpressionEvaluator;
import org.codehaus.plexus.configuration.xml.XmlPlexusConfiguration;
import org.codehaus.plexus.util.xml.Xpp3DomBuilder;
import org.junit.jupiter.api.Test;

import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * How Maven binds the {@code <begin>} element of the {@code <outbox>} block, through the configurator
 * Maven configures a mojo with: an empty {@code <begin/>} turns begin messages on as one with content
 * does, and a block without it leaves them off.
 */
class OutboxBeginBindingTest {

    @Test
    void anEmptyBegin_turnsBeginMessagesOn_withTheCommonPayloadOnly() throws Exception {
        var outbox = configured("<begin/>");
        assertThat(outbox.begin()).hasValueSatisfying(begin -> {
            assertThat(begin.event()).isEmpty();
            assertThat(begin.payload()).isEmpty();
        });
    }

    @Test
    void aBeginWithContent_carriesItsEventAndPayload() throws Exception {
        var outbox = configured("<begin><event>Context</event><payload>where: $scope.coordinate</payload></begin>");
        assertThat(outbox.begin()).hasValueSatisfying(begin -> {
            assertThat(begin.event()).hasValue("Context");
            assertThat(begin.payload()).hasValue("where: $scope.coordinate");
        });
    }

    @Test
    void noBegin_leavesBeginMessagesOff() throws Exception {
        assertThat(configured("").begin()).isEmpty();
    }

    private static no.sikt.graphitron.model.config.OutboxConfig configured(String begin) throws Exception {
        var mojo = new GenerateMojo();
        var dom = Xpp3DomBuilder.build(new StringReader(
            "<configuration><outbox><table>outbox</table>" + begin + "</outbox></configuration>"));
        new BasicComponentConfigurator().configureComponent(mojo, new XmlPlexusConfiguration(dom),
            new DefaultExpressionEvaluator(), null);
        return mojo.buildOutboxConfig();
    }
}
