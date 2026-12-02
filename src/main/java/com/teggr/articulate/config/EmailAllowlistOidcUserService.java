package com.teggr.articulate.config;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

class EmailAllowlistOidcUserService implements OAuth2UserService<OidcUserRequest, OidcUser> {

    private final Set<String> allowedEmails;
    private final OAuth2UserService<OidcUserRequest, OidcUser> delegate;

    EmailAllowlistOidcUserService(String allowedEmails) {
        this(allowedEmails, new OidcUserService());
    }

    EmailAllowlistOidcUserService(String allowedEmails, OAuth2UserService<OidcUserRequest, OidcUser> delegate) {
        this.allowedEmails = Arrays.stream(allowedEmails.split(","))
                .map(String::strip)
                .filter(email -> !email.isEmpty())
                .map(email -> email.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        this.delegate = delegate;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest userRequest) throws OAuth2AuthenticationException {
        OidcUser user = delegate.loadUser(userRequest);
        String email = user.getEmail();
        if (!Boolean.TRUE.equals(user.getEmailVerified()) || email == null
                || !allowedEmails.contains(email.toLowerCase(Locale.ROOT))) {
            throw new OAuth2AuthenticationException(new OAuth2Error("access_denied"), "Access denied");
        }
        return user;
    }
}
