package com.teggr.articulate.config;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtDecoderFactory;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.filter.ForwardedHeaderFilter;
import org.springframework.web.util.UriComponentsBuilder;

import com.teggr.articulate.articles.ArticleResult;
import com.teggr.articulate.articles.ArticleResponse;
import com.teggr.articulate.articles.ArticleService;
import com.teggr.articulate.articles.web.ArticlesController;
import com.teggr.articulate.articles.web.GenerateController;
import com.teggr.articulate.articles.web.ShareController;
import com.teggr.articulate.web.LandingController;
import com.teggr.articulate.youtube.YouTubeVideoIdExtractor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

@WebMvcTest(value = {LandingController.class, GenerateController.class, ArticlesController.class, ShareController.class},
        properties = "articulate.security.allowed-emails=approved@example.test")
@Import({SecurityConfig.class, SecurityIntegrationTest.OidcTestConfiguration.class})
class SecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ArticleService articleService;

    @MockitoBean
    private YouTubeVideoIdExtractor videoIdExtractor;

    @MockitoBean
    private OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokenClient;

    @MockitoBean
    private JwtDecoderFactory<ClientRegistration> decoderFactory;

    private JwtDecoder decoder;

    @BeforeEach
    void setUp() {
        decoder = mock(JwtDecoder.class);
        when(decoderFactory.createDecoder(any())).thenReturn(decoder);
        when(tokenClient.getTokenResponse(any())).thenReturn(OAuth2AccessTokenResponse
                .withToken("test-access-token")
                .tokenType(OAuth2AccessToken.TokenType.BEARER)
                .scopes(Set.of("openid", "profile", "email"))
                .additionalParameters(Map.of("id_token", "test-id-token"))
                .build());
    }

    @Test
    void landingPageIsPublicAndLinksToOidc() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(view().name("landingView"))
                .andExpect(model().attribute("loginUrl", "/oauth2/authorization/auth0"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/app.css", "/app.css?v=1", "/share-actions.js", "/favicon.ico"})
    void staticAssetsArePublic(String path) throws Exception {
        mockMvc.perform(get(path)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/generate", "/generate/anything", "/articles", "/articles/private", "/other",
            "/articles?x=.css", "/articles/private?x=.js", "/generate?url=.css"})
    void protectedRoutesInitiateOidcLogin(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", "/oauth2/authorization/auth0"));
    }

    @Test
    void sharePageIsPublic() throws Exception {
        when(articleService.findById("shared")).thenReturn(Optional.of(
                new ArticleResult("shared", "2026-01-01T00:00:00Z", "transcript", "Title", "# Title")));
        when(articleService.findResponseById("shared")).thenReturn(Optional.of(
                new ArticleResponse("Title", "# Title", "<h1>Title</h1>")));
        mockMvc.perform(get("/share/shared")).andExpect(status().isOk());
    }

    @Test
    void missingPublicShareReturnsNotFoundWithoutLogin() throws Exception {
        when(articleService.findById("missing")).thenReturn(Optional.empty());
        mockMvc.perform(get("/share/missing")).andExpect(status().isNotFound());
    }

    @Test
    void loginUsesAuthorizationCodeAndForwardedHttpsCallback() throws Exception {
        MvcResult result = mockMvc.perform(get("/oauth2/authorization/auth0")
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "articulate.example")
                        .header("X-Forwarded-Port", "443"))
                .andExpect(status().isFound()).andReturn();
        var parameters = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl())
                .build().getQueryParams();
        assertThat(parameters.getFirst("response_type")).isEqualTo("code");
        assertThat(parameters.getFirst("redirect_uri"))
                .isEqualTo("https://articulate.example/login/oauth2/code/auth0");
        assertThat(parameters.getFirst("scope")).contains("openid", "profile", "email");
        assertThat(parameters.getFirst("state")).isNotBlank();
        assertThat(parameters.getFirst("nonce")).isNotBlank();
        assertThat(result.getResponse().getRedirectedUrl()).doesNotContain("test-secret");
    }

    @Test
    void verifiedAllowlistedLoginRestoresSavedUrlAndSession() throws Exception {
        MockHttpSession session = (MockHttpSession) mockMvc.perform(get("/generate")
                        .queryParam("url", "https://youtube.com/watch?v=abc1234DEFG"))
                .andExpect(status().isFound())
                .andExpect(request().sessionAttribute("SPRING_SECURITY_SAVED_REQUEST",
                        org.hamcrest.Matchers.notNullValue()))
                .andReturn().getRequest().getSession();

        MvcResult result = completeLogin(session, "APPROVED@example.test", true)
                .andExpect(authenticated())
                .andExpect(header().string("Location", containsString("/generate?url=")))
                .andReturn();
        assertThat(java.net.URI.create(result.getResponse().getRedirectedUrl()).getQuery())
                .isEqualTo("url=https://youtube.com/watch?v=abc1234DEFG");
        mockMvc.perform(get("/generate").session(session)).andExpect(status().isOk());
        mockMvc.perform(get("/articles").session(session)).andExpect(status().isOk());
    }

    @Test
    void loginWithoutSavedRequestDefaultsToArticles() throws Exception {
        completeLogin(new MockHttpSession(), "approved@example.test", true)
                .andExpect(authenticated())
                .andExpect(header().string("Location", "/articles"));
    }

    @Test
    void unverifiedMissingAndUnlistedEmailsAreDeniedWithoutAuthentication() throws Exception {
        for (String email : new String[] {"approved@example.test", "other@example.test", null}) {
            MockHttpSession session = new MockHttpSession();
            completeLogin(session, email, !"approved@example.test".equals(email))
                    .andExpect(status().isForbidden())
                    .andExpect(status().reason("Access denied"))
                    .andExpect(unauthenticated());
            assertThat(session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)).isNull();
            mockMvc.perform(get("/articles").session(session)).andExpect(status().isFound());
        }
    }

    @Test
    void callbackWithoutValidStateIsDenied() throws Exception {
        mockMvc.perform(get("/login/oauth2/code/auth0").param("code", "test-code").param("state", "invalid"))
                .andExpect(status().isForbidden())
                .andExpect(unauthenticated());
    }

    @Test
    void internalErrorDispatchDoesNotStartAnotherLogin() throws Exception {
        mockMvc.perform(get("/error").with(request -> {
                    request.setDispatcherType(jakarta.servlet.DispatcherType.ERROR);
                    return request;
                }))
                .andExpect(status().isInternalServerError())
                .andExpect(header().doesNotExist("Location"));
        mockMvc.perform(get("/error"))
                .andExpect(status().isFound());
    }

    @Test
    void logoutRequiresCsrfAndClearsSessionThroughProviderLogout() throws Exception {
        MockHttpSession session = new MockHttpSession();
        completeLogin(session, "approved@example.test", true).andExpect(authenticated());
        mockMvc.perform(post("/logout").session(session)).andExpect(status().isForbidden());
        mockMvc.perform(post("/generate").session(session)).andExpect(status().isForbidden());
        MvcResult result = mockMvc.perform(post("/logout").session(session).with(csrf()))
                .andExpect(status().isFound())
                .andExpect(cookie().maxAge("JSESSIONID", 0))
                .andExpect(unauthenticated())
                .andReturn();
        assertThat(session.isInvalid()).isTrue();
        var redirect = UriComponentsBuilder.fromUriString(result.getResponse().getRedirectedUrl()).build();
        assertThat(redirect.toUriString()).startsWith("https://issuer.example/logout?");
        assertThat(redirect.getQueryParams().getFirst("id_token_hint")).isEqualTo("test-id-token");
        assertThat(redirect.getQueryParams().getFirst("post_logout_redirect_uri"))
                .isEqualTo("https://articulate.example/");
        mockMvc.perform(get("/articles")).andExpect(status().isFound());
    }

    @Test
    void localPasswordLoginIsNotEnabled() throws Exception {
        mockMvc.perform(post("/login").with(csrf())
                        .param("username", "articulate").param("password", "change-me"))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", containsString("/oauth2/authorization/auth0")))
                .andExpect(unauthenticated());
    }

    private org.springframework.test.web.servlet.ResultActions completeLogin(
            MockHttpSession session, String email, boolean verified) throws Exception {
        mockMvc.perform(get("/oauth2/authorization/auth0").session(session))
                .andExpect(status().isFound());
        OAuth2AuthorizationRequest saved = (OAuth2AuthorizationRequest) session.getAttribute(
                "org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizationRequestRepository.AUTHORIZATION_REQUEST");
        Jwt.Builder jwt = Jwt.withTokenValue("test-id-token").header("alg", "RS256")
                .subject("test-subject").issuer("https://issuer.example/")
                .audience(List.of("test-client"))
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
                .claim("nonce", saved.getAdditionalParameters().get("nonce"))
                .claim("email_verified", verified);
        if (email != null) {
            jwt.claim("email", email);
        }
        when(decoder.decode("test-id-token")).thenReturn(jwt.build());
        return mockMvc.perform(get("/login/oauth2/code/auth0").session(session)
                .param("code", "test-code").param("state", saved.getState()));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class OidcTestConfiguration {
        @Bean
        ClientRegistrationRepository clientRegistrations() {
            return new InMemoryClientRegistrationRepository(ClientRegistration.withRegistrationId("auth0")
                    .clientId("test-client").clientSecret("test-secret")
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                    .scope("openid", "profile", "email")
                    .authorizationUri("https://issuer.example/authorize")
                    .tokenUri("https://issuer.example/token")
                    .jwkSetUri("https://issuer.example/jwks")
                    .issuerUri("https://issuer.example/")
                    .providerConfigurationMetadata(Map.of("end_session_endpoint", "https://issuer.example/logout"))
                    .build());
        }

        @Bean
        ForwardedHeaderFilter forwardedHeaderFilter() {
            return new ForwardedHeaderFilter();
        }
    }
}
