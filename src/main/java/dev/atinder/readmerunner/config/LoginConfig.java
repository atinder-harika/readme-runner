package dev.atinder.readmerunner.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.CsrfConfigurer;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/** Starting a run needs a GitHub login. Everything else can be seen without one. Without a client id, login is off. */
@Configuration
@Profile("!worker")
public class LoginConfig {

    private static final Logger log = LoggerFactory.getLogger(LoginConfig.class);

    @Bean
    SecurityFilterChain login(HttpSecurity http, @Value("${github.login.client-id}") String clientId,
            @Value("${github.login.client-secret}") String clientSecret, @Value("${github.login.url}") String githubUrl,
            @Value("${github.api-url}") String apiUrl) {
        if (clientId.isBlank()) {
            log.warn("GITHUB_CLIENT_ID is not set, so anyone who can open the site can start runs");
            // Without a login there is no session that another website could misuse.
            return http.csrf(CsrfConfigurer::disable).build();
        }
        // No scopes: GitHub then only tells us what is public anyway.
        ClientRegistration github = ClientRegistration.withRegistrationId("github")
                .clientId(clientId)
                .clientSecret(clientSecret)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .authorizationUri(githubUrl + "/login/oauth/authorize")
                .tokenUri(githubUrl + "/login/oauth/access_token")
                .userInfoUri(apiUrl + "/user")
                .userNameAttributeName("id")
                .build();
        return http
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.POST, "/runs").authenticated()
                        .requestMatchers("/sign-in", "/*/*/sign-in").authenticated()
                        .anyRequest().permitAll())
                // Workers send a token instead of a cookie, so other websites can't call these for them.
                .csrf(csrf -> csrf.spa().ignoringRequestMatchers("/internal/**"))
                // The page can't follow a redirect to GitHub from a background request, so it gets a 401.
                .exceptionHandling(errors -> errors.defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                        PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/runs")))
                .oauth2Login(login -> login
                        .clientRegistrationRepository(new InMemoryClientRegistrationRepository(github))
                        .failureHandler((request, response, e) -> {
                            log.warn("A GitHub login failed: {}", e.getMessage());
                            response.sendRedirect("/");
                        }))
                .logout(logout -> logout.logoutSuccessUrl("/"))
                .build();
    }
}
