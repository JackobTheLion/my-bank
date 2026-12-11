package ru.yandex.practicum.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
public class GatewayClientConfiguration {

    @Bean
    public RestClient gatewayRestClient(
            RestClient.Builder builder,
            @Value("${gateway.base-url}") String baseUrl,
            OAuth2AuthorizedClientManager authorizedClientManager
    ) {
        OAuth2ClientHttpRequestInterceptor interceptor =
                new OAuth2ClientHttpRequestInterceptor(authorizedClientManager);
        interceptor.setClientRegistrationIdResolver(request -> "keycloak");
        return builder.baseUrl(baseUrl)
                .requestInterceptor(interceptor)
                .build();
    }

    @Bean
    public OAuth2UserService<OidcUserRequest, OidcUser> oidcUserService(RestTemplateBuilder builder) {
        DefaultOAuth2UserService userInfoClient = new DefaultOAuth2UserService();
        userInfoClient.setRestOperations(builder.errorHandler(new OAuth2ErrorResponseErrorHandler()).build());
        OidcUserService userService = new OidcUserService();
        userService.setOauth2UserService(userInfoClient);
        return userService;
    }
}
