package ch.admin.bit.jeap.governance.secscan.httpcheck;

import ch.admin.bit.jeap.governance.domain.plugin.security.api.HttpEndpoint;
import ch.admin.bit.jeap.governance.secscan.domain.HttpEndpointSecurityChecker;
import ch.admin.bit.jeap.reaction.observer.core.domain.ReactionRecorder;
import ch.admin.bit.jeap.reaction.observer.http.ReactionObserverHttpAutoConfiguration;
import ch.admin.bit.jeap.reaction.observer.http.UnobservedRestClientBuilderAutoConfiguration;
import ch.admin.bit.jeap.rest.tracing.AddSenderSystemHeaderToRestClient;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.restclient.RestClientCustomizer;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * The probes of the security scan must not become reactions of the service, and the service must start whether or
 * not it observes reactions. A unit test cannot show either: the observation is added by auto-configurations of
 * the Reaction Observer, depending on its properties.
 */
class HttpCheckReactionObservationTest {

    private static final String REACTION_MODEL_VERSION_HEADER = "JEAP-REACTION-MODEL-VERSION";
    private static final String CUSTOMIZER_HEADER = "X-Customized";

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(RestClientAutoConfiguration.class,
                    UnobservedRestClientBuilderAutoConfiguration.class, ReactionObserverHttpAutoConfiguration.class))
            .withUserConfiguration(HttpCheckPropertiesConfiguration.class, HttpCheckConfiguration.class)
            // Stands in for the customizers of the jEAP starters, e.g. the rest tracing adding the caller name
            .withBean(RestClientCustomizer.class, () -> builder -> builder
                    .defaultHeader(CUSTOMIZER_HEADER, "true")
                    .defaultHeader(AddSenderSystemHeaderToRestClient.APPLICATION_NAME_HEADER, "governance"));

    private final List<String> receivedModelVersionHeaders = new CopyOnWriteArrayList<>();
    private final List<String> receivedCustomizerHeaders = new CopyOnWriteArrayList<>();
    private final List<String> receivedCallerHeaders = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private String serverUrl;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/endpoint", exchange -> {
            receivedModelVersionHeaders.add(header(exchange, REACTION_MODEL_VERSION_HEADER));
            receivedCustomizerHeaders.add(header(exchange, CUSTOMIZER_HEADER));
            receivedCallerHeaders.add(header(exchange, AddSenderSystemHeaderToRestClient.APPLICATION_NAME_HEADER));
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
        });
        server.start();
        serverUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"jeap.reaction.observer.enabled=false", "jeap.reaction.observer.model-version=1"})
    void startsAndProbesWhenHttpRequestsAreNotObserved(String property) {
        contextRunner.withPropertyValues(property).run(context -> {
            assertThat(context).hasNotFailed();

            var result = context.getBean(HttpEndpointSecurityChecker.class)
                    .check(serverUrl, new HttpEndpoint("/api/endpoint", "GET"));

            assertThat(result.failed()).isFalse();
            assertThat(receivedModelVersionHeaders).containsExactly("none");
            // The other customizers of the Spring Boot builder apply, the caller name is removed as before
            assertThat(receivedCustomizerHeaders).containsExactly("true");
            assertThat(receivedCallerHeaders).containsExactly("none");
        });
    }

    @Test
    void probesAreNotObservedWhenHttpRequestsAreObserved() {
        contextRunner.withPropertyValues("jeap.reaction.observer.model-version=2")
                // Provided by the Reaction Observer starter in an instance, which this module does not depend on
                .withBean(ReactionRecorder.class, () -> mock(ReactionRecorder.class))
                .run(context -> {
            assertThat(context).hasNotFailed();

            // Control: a client of the Spring Boot builder is observed and asks the provider to name the operation
            context.getBean(RestClient.Builder.class).build()
                    .get().uri(serverUrl + "/api/endpoint")
                    .exchange((request, response) -> response.getStatusCode());
            context.getBean(HttpEndpointSecurityChecker.class)
                    .check(serverUrl, new HttpEndpoint("/api/endpoint", "GET"));

            assertThat(receivedModelVersionHeaders).containsExactly("2", "none");
            assertThat(receivedCustomizerHeaders).containsExactly("true", "true");
        });
    }

    private static String header(HttpExchange exchange, String name) {
        String value = exchange.getRequestHeaders().getFirst(name);
        return value == null ? "none" : value;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(HttpCheckConfigurationProperties.class)
    static class HttpCheckPropertiesConfiguration {
    }
}
