package ru.yandex.practicum.config;

import org.springframework.boot.autoconfigure.security.oauth2.client.OAuth2ClientProperties;
import org.springframework.boot.autoconfigure.security.oauth2.client.OAuth2ClientPropertiesMapper;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;

import java.util.Map;

@Configuration(proxyBeanMethods = false)
public class KeycloakClientConfiguration {

    @Bean
    public ClientRegistrationRepository clientRegistrationRepository(Environment environment) {
        OAuth2ClientProperties properties = Binder.get(environment)
                .bind("spring.security.oauth2.client", OAuth2ClientProperties.class)
                .orElseThrow(() -> new IllegalStateException("OAuth client configuration is required"));
        OAuth2ClientProperties.Provider provider = properties.getProvider().get("keycloak");
        String issuer = provider.getIssuerUri();

        // Endpoints заданы в YAML: публичное имя issuer не требуется разрешать внутри пода.
        provider.setIssuerUri(null);
        ClientRegistration registration = new OAuth2ClientPropertiesMapper(properties)
                .asClientRegistrations().get("keycloak");
        return new InMemoryClientRegistrationRepository(ClientRegistration.withClientRegistration(registration)
                // Сохраняем проверку issuer в ID token и публичный адрес выхода для браузера.
                .issuerUri(issuer)
                .providerConfigurationMetadata(Map.of("end_session_endpoint", issuer + "/protocol/openid-connect/logout"))
                .build());
    }
}
