package ru.yandex.practicum.mybank.testsupport;

import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.DefaultResourceLoader;
import org.testcontainers.kafka.KafkaContainer;
import ru.yandex.practicum.mybank.accounts.AccountsApplication;
import ru.yandex.practicum.mybank.cash.CashApplication;
import ru.yandex.practicum.mybank.notifications.NotificationsApplication;
import ru.yandex.practicum.mybank.transfer.TransferApplication;

import java.util.*;

public final class NotificationIntegrationApplications {

    private NotificationIntegrationApplications() {
    }

    public static ConfigurableApplicationContext accounts(KafkaContainer kafka, String topic, Class<?>... additionalSources) {
        List<String> arguments = arguments(kafka);
        arguments.add("--spring.datasource.url=jdbc:h2:mem:accounts_" + UUID.randomUUID()
                + ";MODE=PostgreSQL;INIT=CREATE SCHEMA IF NOT EXISTS accounts");
        arguments.add("--spring.datasource.username=sa");
        arguments.add("--spring.datasource.password=");
        arguments.add("--accounts.database.schema=accounts");
        arguments.add("--spring.kafka.template.default-topic=" + topic);
        arguments.add("--accounts.notifications.scheduling-enabled=false");
        return new SpringApplicationBuilder(AccountsApplication.class).sources(additionalSources)
                .properties(applicationProperties(AccountsApplication.class))
                .run(arguments.toArray(String[]::new));
    }

    public static ConfigurableApplicationContext money(String service, KafkaContainer kafka, String topic,
                                                       String database, int accountsPort, int tokenPort,
                                                       Class<?>... additionalSources) {
        Class<?> application = service.equals("cash") ? CashApplication.class : TransferApplication.class;
        List<String> arguments = arguments(kafka);
        arguments.add("--spring.datasource.url=jdbc:h2:mem:" + database
                + ";DB_CLOSE_DELAY=-1;MODE=PostgreSQL;INIT=CREATE SCHEMA IF NOT EXISTS " + service);
        arguments.add("--spring.datasource.username=sa");
        arguments.add("--spring.datasource.password=");
        arguments.add("--operations.database.schema=" + service);
        arguments.add("--operations.scheduling-enabled=false");
        arguments.add("--spring.kafka.template.default-topic=" + topic);
        arguments.add("--accounts.base-url=http://localhost:" + accountsPort);
        arguments.add("--spring.security.oauth2.client.provider.keycloak.token-uri=http://localhost:" + tokenPort + "/token");
        arguments.add("--spring.security.oauth2.client.registration." + service + ".client-secret=test-secret");
        return new SpringApplicationBuilder(application).sources(additionalSources).properties(applicationProperties(application))
                .run(arguments.toArray(String[]::new));
    }

    public static ConfigurableApplicationContext notifications(KafkaContainer kafka, String topic, String group,
                                                               Class<?>... additionalSources) {
        return notifications(kafka, topic, topic + ".dlt", group, additionalSources);
    }

    public static ConfigurableApplicationContext notifications(KafkaContainer kafka, String topic, String deadLetterTopic,
                                                               String group, Class<?>... additionalSources) {
        List<String> arguments = arguments(kafka);
        arguments.add("--notifications.topic=" + topic);
        arguments.add("--notifications.dead-letter-topic=" + deadLetterTopic);
        arguments.add("--spring.kafka.consumer.group-id=" + group);
        arguments.add("--notifications.logging.enabled=true");
        arguments.add("--logging.pattern.console=%-5level [%X{traceId:-}-%X{spanId:-}] %msg %kvp%n%wEx");
        // Accounts добавляет JDBC и Liquibase в тестовый classpath, но consumer не использует БД.
        arguments.add("--spring.autoconfigure.exclude="
                + "org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.liquibase.LiquibaseAutoConfiguration,"
                + "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration");
        return new SpringApplicationBuilder(NotificationsApplication.class).sources(additionalSources)
                .properties(applicationProperties(NotificationsApplication.class))
                .run(arguments.toArray(String[]::new));
    }

    public static Map<String, Object> applicationProperties(Class<?> application) {
        String location = application.getProtectionDomain().getCodeSource().getLocation().toExternalForm();
        String configuration = location.endsWith(".jar")
                ? "jar:" + location + "!/application.yaml" : location + "application.yaml";
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new DefaultResourceLoader().getResource(configuration));
        Properties properties = yaml.getObject();
        Map<String, Object> result = new HashMap<>();
        properties.forEach((key, value) -> result.put(key.toString(), value));
        return result;
    }

    private static List<String> arguments(KafkaContainer kafka) {
        return new ArrayList<>(List.of(
                "--spring.config.location=optional:classpath:/no-external-configuration.yaml",
                "--spring.kafka.bootstrap-servers=" + kafka.getBootstrapServers(),
                "--spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://localhost:1/unused",
                "--management.zipkin.tracing.export.enabled=false",
                "--server.port=0",
                "--spring.main.banner-mode=off",
                "--logging.level.org.apache.kafka=WARN",
                "--logging.level.org.springframework.kafka=WARN"
        ));
    }
}
