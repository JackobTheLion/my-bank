package ru.yandex.practicum.mybank.testsupport;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

@TestConfiguration(proxyBeanMethods = false)
public class MoneyJwtTestConfiguration {
    @Bean
    public JwtDecoder operationJwtDecoder() {
        return token -> Jwt.withTokenValue(token).header("alg", "RS256").subject("service-account-test")
                .claim("scope", "accounts:cash accounts:transfer").build();
    }
}
