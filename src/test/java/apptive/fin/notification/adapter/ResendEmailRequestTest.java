package apptive.fin.notification.adapter;

import apptive.fin.notification.NotificationProperties;
import apptive.fin.notification.dto.EmailSendRequest;
import apptive.fin.notification.dto.EmailSendResult;
import apptive.fin.notification.entity.MailType;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.WebClient;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/** 가짜 Resend 서버로 실제 HTTP 요청 본문을 확인한다. */
class ResendEmailRequestTest {

    private HttpServer server;
    private ResendEmailAdapter adapter;
    private volatile String requestBody;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/emails", exchange -> {
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] response = "{\"id\":\"msg-1\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", MediaType.APPLICATION_JSON_VALUE);
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        adapter = new ResendEmailAdapter(new NotificationProperties(
                new NotificationProperties.Resend("key", ""), new NotificationProperties.Mail("from@example.com"),
                null, null, null, null, null));
        ReflectionTestUtils.setField(adapter, "webClient",
                WebClient.create("http://" + server.getAddress().getAddress().getHostAddress() + ":" + server.getAddress().getPort()));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void 알림_메일에는_원클릭_수신거부_헤더를_넣는다() {
        EmailSendResult result = adapter.send(new EmailSendRequest(
                "to@example.com", "제목", "<p>본문</p>", MailType.DEADLINE, "https://api/unsubscribe?email=a&sig=b"));

        assertThat(result).isEqualTo(EmailSendResult.success("msg-1"));
        assertThat(requestBody)
                .contains("\"to\":\"to@example.com\"", "\"subject\":\"제목\"", "\"from\":\"from@example.com\"")
                .contains("\"List-Unsubscribe\":\"<https://api/unsubscribe?email=a&sig=b>\"")
                .contains("\"List-Unsubscribe-Post\":\"List-Unsubscribe=One-Click\"");
    }

    @Test
    void 인증_메일에는_수신거부_헤더가_없다() {
        adapter.send(EmailSendRequest.of("to@example.com", "제목", "본문", MailType.VERIFICATION));

        assertThat(requestBody).doesNotContain("List-Unsubscribe");
    }
}
