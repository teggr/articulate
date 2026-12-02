package com.teggr.articulate.config;

import java.time.Instant;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EmailAllowlistOidcUserServiceTest {

    @Test
    void acceptsVerifiedEmailsCaseInsensitivelyAndTrimsConfiguration() {
        OidcUser user = user(Map.of("email", "APPROVED@example.test", "email_verified", true));
        assertThat(service(" , other@example.test, Approved@Example.Test , ", user).loadUser(null)).isSameAs(user);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", ",, ,", "other@example.test"})
    void emptyOrNonMatchingAllowlistFailsClosed(String allowlist) {
        assertDenied(allowlist, Map.of("email", "approved@example.test", "email_verified", true));
    }

    @Test
    void missingAndUnverifiedClaimsFailClosed() {
        assertDenied("approved@example.test", Map.of("email_verified", true));
        assertDenied("approved@example.test", Map.of("email", "approved@example.test"));
        assertDenied("approved@example.test", Map.of("email", "approved@example.test", "email_verified", false));
        assertDenied("approved@example.test", Map.of("email", "", "email_verified", true));
    }

    @Test
    void delegatesProtocolAndUserInfoProcessing() {
        @SuppressWarnings("unchecked")
        OAuth2UserService<OidcUserRequest, OidcUser> delegate = mock(OAuth2UserService.class);
        OidcUserRequest request = mock(OidcUserRequest.class);
        OidcUser user = user(Map.of("email", "approved@example.test", "email_verified", true));
        when(delegate.loadUser(request)).thenReturn(user);
        assertThat(new EmailAllowlistOidcUserService("approved@example.test", delegate).loadUser(request))
                .isSameAs(user);
        verify(delegate).loadUser(request);
    }

    private void assertDenied(String allowlist, Map<String, Object> claims) {
        assertThatThrownBy(() -> service(allowlist, user(claims)).loadUser(null))
                .isInstanceOf(OAuth2AuthenticationException.class)
                .hasMessage("Access denied");
    }

    private EmailAllowlistOidcUserService service(String allowlist, OidcUser user) {
        return new EmailAllowlistOidcUserService(allowlist, request -> user);
    }

    private OidcUser user(Map<String, Object> claims) {
        var allClaims = new java.util.HashMap<>(claims);
        allClaims.put("sub", "test-subject");
        return new DefaultOidcUser(java.util.List.of(), new OidcIdToken(
                "test-id-token", Instant.now(), Instant.now().plusSeconds(300), allClaims));
    }
}
