package dev.atinder.readmerunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.sun.net.httpserver.HttpServer;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.util.UriComponentsBuilder;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import dev.atinder.readmerunner.sandbox.Language;
import dev.atinder.readmerunner.sandbox.Part;
import dev.atinder.readmerunner.service.GitHubClient;
import dev.atinder.readmerunner.service.GitHubClient.Repo;

/** The whole login, against a fake GitHub. */
@SpringBootTest(properties = { "worker.token=test-token", "github.login.client-id=test-id",
        "github.login.client-secret=test-secret" })
@AutoConfigureMockMvc
@Testcontainers
class LoginTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18");

    static final HttpServer fakeGitHub = startServer();

    @MockitoBean
    GitHubClient github;
    @Autowired
    MockMvcTester mvc;
    @Autowired
    JdbcTemplate jdbc;

    @DynamicPropertySource
    static void useTheFakeGitHub(DynamicPropertyRegistry properties) {
        String url = "http://localhost:" + fakeGitHub.getAddress().getPort();
        properties.add("github.login.url", () -> url);
        properties.add("github.api-url", () -> url);
    }

    @AfterAll
    static void stopServer() {
        fakeGitHub.stop(0);
    }

    @BeforeEach
    void emptyTheTable() {
        jdbc.update("DELETE FROM runs");
    }

    @Test
    void signingInLeadsBackToTheRepoAndAllowsRuns() {
        when(github.find("a", "b")).thenReturn(new Repo("a/b", null, 1, 1, "sha",
                List.of(new Part("", Language.NODE)), List.of()));
        MockHttpSession session = signIn();

        MvcTestResult page = mvc.get().uri("/a/b").session(session).exchange();
        assertThat(page).bodyText().contains("octocat@sandbox", "Run this repo", "Sign out").doesNotContain("Sign in");

        Cookie token = page.getResponse().getCookie("XSRF-TOKEN");
        assertThat(start(session, token)).hasStatus(202);
        assertThat(runs()).isEqualTo(1);
        // Another website can make the browser send its cookies, but can't read the token.
        assertThat(start(session, null)).hasStatus(403);
        assertThat(runs()).isEqualTo(1);
    }

    @Test
    void visitorsCanLookButNotRun() {
        MvcTestResult page = mvc.get().uri("/a/b").exchange();
        assertThat(page).hasStatusOk().bodyText().contains("guest@sandbox", "Sign in with GitHub to run it");

        assertThat(start(new MockHttpSession(), page.getResponse().getCookie("XSRF-TOKEN"))).hasStatus(401);
        assertThat(runs()).isZero();
    }

    @Test
    void anAnswerWeDidNotAskForIsRefused() {
        MockHttpSession session = new MockHttpSession();
        assertThat(mvc.get().uri("/login/oauth2/code/github?code=stolen&state=made-up").session(session))
                .hasStatus(302).hasRedirectedUrl("/");
        assertThat(mvc.get().uri("/").session(session)).bodyText().contains("guest@sandbox");
    }

    @Test
    void workersStillOnlyNeedTheirToken() {
        assertThat(mvc.post().uri("/internal/jobs/claim").header("Authorization", "Bearer test-token")
                .contentType(MediaType.APPLICATION_JSON).content("{\"workerId\":\"A\"}")).hasStatus(204);
        assertThat(mvc.post().uri("/internal/jobs/claim").contentType(MediaType.APPLICATION_JSON)
                .content("{\"workerId\":\"A\"}")).hasStatus(401);
    }

    private MockHttpSession signIn() {
        MockHttpSession session = new MockHttpSession();
        MvcTestResult asked = mvc.get().uri("/a/b/sign-in").accept(MediaType.TEXT_HTML).session(session)
                .exchange();
        MvcTestResult sent = mvc.get().uri(path(asked.getResponse().getRedirectedUrl())).session(session).exchange();
        var toGitHub = UriComponentsBuilder.fromUriString(sent.getResponse().getRedirectedUrl()).build();
        assertThat(toGitHub.getPath()).isEqualTo("/login/oauth/authorize");
        assertThat(toGitHub.getQueryParams()).containsKey("state").doesNotContainKey("scope");

        String state = java.net.URLDecoder.decode(toGitHub.getQueryParams().getFirst("state"), StandardCharsets.UTF_8);
        MvcTestResult back = mvc.get().uri("/login/oauth2/code/github").param("code", "a-code").param("state", state)
                .session(session).exchange();
        MvcTestResult page = mvc.get().uri(path(back.getResponse().getRedirectedUrl())).session(session).exchange();
        assertThat(page).hasRedirectedUrl("/a/b");
        return session;
    }

    private static String path(String url) {
        return url.replaceFirst("^http://localhost", "");
    }

    private MvcTestResult start(MockHttpSession session, Cookie token) {
        var request = mvc.post().uri("/runs").session(session).contentType(MediaType.APPLICATION_JSON)
                .content("{\"repoUrl\":\"https://github.com/a/b\"}");
        return (token == null ? request : request.cookie(token).header("X-XSRF-TOKEN", token.getValue())).exchange();
    }

    private int runs() {
        return jdbc.queryForObject("SELECT count(*) FROM runs", Integer.class);
    }

    private static HttpServer startServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            answer(server, "/login/oauth/access_token", "{\"access_token\":\"t\",\"token_type\":\"bearer\",\"scope\":\"\"}");
            answer(server, "/user", "{\"id\":583231,\"login\":\"octocat\"}");
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void answer(HttpServer server, String path, String json) {
        server.createContext(path, exchange -> {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
    }
}
