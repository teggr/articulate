package com.teggr.articulate.config;

import jakarta.servlet.DispatcherType;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    EmailAllowlistOidcUserService oidcUserService(
            @Value("${articulate.security.allowed-emails:}") String allowedEmails) {
        return new EmailAllowlistOidcUserService(allowedEmails);
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            ClientRegistrationRepository clientRegistrations,
            EmailAllowlistOidcUserService oidcUserService,
            @Value("${articulate.security.base-url}") String baseUrl) throws Exception {
        HttpSessionRequestCache requestCache = new HttpSessionRequestCache();
        requestCache.setMatchingRequestParameterName(null);
        OidcClientInitiatedLogoutSuccessHandler logoutSuccessHandler =
                new OidcClientInitiatedLogoutSuccessHandler(clientRegistrations);
        logoutSuccessHandler.setPostLogoutRedirectUri(baseUrl);

        http
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(HttpMethod.GET, "/").permitAll()
                        .requestMatchers(HttpMethod.GET, "/app.css", "/share-actions.js", "/favicon.ico",
                                "/css/**", "/js/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/share/**").permitAll()
                        .requestMatchers("/generate/**").authenticated()
                        .requestMatchers("/articles/**").authenticated()
                        .anyRequest().authenticated())
                .requestCache(cache -> cache.requestCache(requestCache))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(new LoginUrlAuthenticationEntryPoint("/oauth2/authorization/auth0")))
                .oauth2Login(oidc -> oidc
                        .loginPage("/oauth2/authorization/auth0")
                        .userInfoEndpoint(userInfo -> userInfo.oidcUserService(oidcUserService))
                        .failureHandler((request, response, exception) ->
                                response.sendError(403, "Access denied"))
                        .permitAll()
                        .defaultSuccessUrl("/articles"))
                .logout(logout -> logout
                        .deleteCookies("JSESSIONID")
                        .logoutSuccessHandler(logoutSuccessHandler));

        return http.build();
    }
}
