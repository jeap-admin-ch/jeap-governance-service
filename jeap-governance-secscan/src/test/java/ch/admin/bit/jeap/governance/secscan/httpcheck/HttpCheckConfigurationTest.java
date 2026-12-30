package ch.admin.bit.jeap.governance.secscan.httpcheck;

import ch.admin.bit.jeap.governance.domain.plugin.security.api.HttpEndpoint;
import ch.admin.bit.jeap.rest.tracing.AddSenderSystemHeaderToRestClient;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class HttpCheckConfigurationTest {

    @ParameterizedTest
    @ValueSource(ints = {200, 302, 401, 403})
    void checkPatchEndpointWithConfiguredHttpClient(int status) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<String> callerHeader = new AtomicReference<>();
        server.createContext("/messages/test/conversation", exchange -> {
            method.set(exchange.getRequestMethod());
            callerHeader.set(exchange.getRequestHeaders().getFirst(AddSenderSystemHeaderToRestClient.APPLICATION_NAME_HEADER));
            if (status == 302) {
                exchange.getResponseHeaders().set("Location", "/protected");
            }
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.createContext("/protected", exchange -> {
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
        });
        server.start();
        try {
            RestClient.Builder builder = RestClient.builder()
                    .defaultHeader(AddSenderSystemHeaderToRestClient.APPLICATION_NAME_HEADER, "governance");
            var checker = new HttpCheckConfiguration().createHttpEndpointSecurityChecker(builder, new HttpCheckConfigurationProperties());

            var result = checker.check("http://127.0.0.1:" + server.getAddress().getPort(),
                    new HttpEndpoint("/messages/{id}/conversation", "PATCH"));

            assertThat(method.get()).isEqualTo("PATCH");
            assertThat(callerHeader.get()).isNull();
            assertThat(result.failed()).isEqualTo(status == 200 || status == 302);
            assertThat(result.reason()).contains(Integer.toString(status));
        } finally {
            server.stop(0);
        }
    }
}
