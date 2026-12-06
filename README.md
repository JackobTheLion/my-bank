# My Bank

Приложение банка на Java 21, Spring Boot и Spring Cloud. Можно менять данные профиля, пополнять счёт, снимать деньги и
делать переводы.

## Сервисы

| Модуль          | Что делает                                  | Порт |
|-----------------|---------------------------------------------|------|
| `front-ui`      | Веб-интерфейс                               | 8080 |
| `gateway`       | Передаёт запросы от интерфейса сервисам     | 8081 |
| `accounts`      | Хранит профили, счета и балансы             | 8082 |
| `cash`          | Пополнение и снятие денег                   | 8083 |
| `transfer`      | Переводы между счетами                      | 8084 |
| `notifications` | Читает Kafka и записывает уведомления в лог | —    |

Общие DTO находятся в `commons`, версии зависимостей — в `bom`. Cash и Transfer содержат свои таблицы-журналы операций,
обработку ошибок и отправку уведомлений в Kafka. Для входа используется Keycloak. В Kubernetes сервисы находят друг
друга через Service/DNS, настройки среды хранятся в ConfigMaps и Secrets. Accounts, Cash, Transfer и Keycloak хранят
данные в PostgreSQL. Для упрощения используем одну базу, одну учетную запись но разные схемы.

Accounts, Cash и Transfer отправляют уведомления через Kafka. Notifications работает без HTTP-сервера и OAuth-клиента.
Consul в проекте не используется.

Запросы на операции с наличными и переводы содержат `operationId` (UUID). Повтор с тем же идентификатором и теми же
параметрами возвращает исходный результат, изменение параметров приводит к HTTP 422. Cash и Transfer сохраняют
запрос до вызова Accounts и повторяют запрос, если его результат неизвестен. Уведомление отправляется после
подтверждения операции.

## Предварительные условия

Для запуска считаем, что уже подготовлены:

- Docker Desktop, Minikube, kubectl и Helm не ниже `3.14`. Для Maven-проверок нужен JDK 21.
- локальный Kubernetes-кластер с контекстом `my-bank` и namespace `dev`;
- Strimzi Operator, настроенный на namespace `dev`.

Адрес Kafka внутри Kubernetes — `bank-kafka-kafka-bootstrap:9092`. Сабчарт Kafka сохранён в зонтичном чарте
инфраструктуры.

## Helm-чарты

Инфраструктура и приложение устанавливаются разными чартами:

| Чарт                 | Что содержит                                                           |
|----------------------|------------------------------------------------------------------------|
| `helm/my-bank-infra` | Сабчарты PostgreSQL, Keycloak, Kafka и общий Secret `bank-credentials` |
| `helm/my-bank`       | Сабчарты Front UI, Gateway, Accounts, Cash, Transfer и Notifications   |

У каждого компонента свои `Chart.yaml`, `values.yaml` и шаблоны. У микросервисов Kafka-настройки находятся в
соответствующих ConfigMaps. Поды загружают их как `application-kubernetes.yaml` вместе с профилем `kubernetes`.
Приложение использует Secret `bank-credentials`, который создаёт инфраструктурный чарт в том же namespace.

Образ, диск и создаваемые схемы PostgreSQL заданы в `helm/my-bank-infra/charts/postgres/values.yaml`; образ и адрес
Keycloak — в `helm/my-bank-infra/charts/keycloak/values.yaml`. Общие пароли и client secrets находятся в
`global.credentials` файла `helm/my-bank-infra/values.yaml`. При изменении схемы сервиса также обновите список
`postgres.schemas` инфраструктурного чарта.

Для Compose realm находится в `keycloak/my-bank-realm.json`, для Kubernetes — прямо в
`helm/my-bank-infra/charts/keycloak/templates/configmap.yaml`. При изменении клиентов, scopes или демопользователей
обновите оба файла. В Helm client secrets и адрес фронта подставляются непосредственно из `global.credentials` и
`global.frontUiUrl`.

Импорт создаёт отсутствующий realm; существующий realm повторный импорт не обновляет.

## Сборка образов

Команды выполняются из корня проекта. Образы получают общий новый тег, чтобы в Minikube запускался именно новый образ:

```bash
IMAGE_TAG=dev-$(date +%Y%m%d%H%M%S)

echo "Building images with tag '$IMAGE_TAG'"

for service in front-ui gateway accounts cash transfer notifications; do
  docker build -f "$service/Dockerfile" -t "my-bank/$service:$IMAGE_TAG" .
  minikube image load -p my-bank "my-bank/$service:$IMAGE_TAG"
done
```

## Установка и запуск

Установите инфраструктурный чарт, пока с отключённым Keycloak, т.к. для него нужен запущенный PostgreSQL:

```bash
helm upgrade --install my-bank helm/my-bank-infra \
  --kube-context my-bank -n dev -f helm/my-bank-infra/values-dev.yaml \
  --set keycloak.enabled=false --wait --timeout 5m
```

Команда создаёт общий Secret `bank-credentials`, PostgreSQL и ресурсы Strimzi для Kafka. Strimzi разворачивает
кластер `bank-kafka` и создаёт топики `bank.notifications` и `bank.notifications.dlt`.

Перед его включением Keycloak проверьте готовность БД.

Включите Keycloak:

```bash
helm upgrade my-bank helm/my-bank-infra \
  --kube-context my-bank -n dev -f helm/my-bank-infra/values-dev.yaml \
  --set keycloak.enabled=true --wait --timeout 5m
```

Дождитесь готовности.

После готовности инфраструктуры установите приложение. Используйте терминал, где задан `IMAGE_TAG`:

```bash
helm upgrade --install my-bank-app helm/my-bank \
  --kube-context my-bank -n dev -f helm/my-bank/values-dev.yaml \
  --set-string "global.imageTag=$IMAGE_TAG" \
  --wait --timeout 5m
```

В `helm/my-bank/values.yaml` задан `global.keycloakUrl: http://keycloak:8180`. Сервисы получают токены и ключи через DNS
сервиса Keycloak; Front UI также использует этот адрес для серверных OAuth-запросов. Браузер использует публичный адрес
`http://keycloak.localhost:8180`; этот же issuer проверяется в токенах. Для входа и выхода используются публичные
endpoints, для серверных запросов — внутренние.

Откройте доступ к Keycloak в отдельном терминале и оставьте его работающим:

```bash
kubectl --context my-bank -n dev port-forward service/keycloak 8180:8180
```

В ещё одном терминале откройте доступ к Front UI:

```bash
kubectl --context my-bank -n dev port-forward service/front-ui 8080:8080
```

- [Банк](http://localhost:8080/account): `ivanov` и `petrov`, пароль `bank-demo-local`.
- [Keycloak](http://keycloak.localhost:8180/admin/): `admin`, пароль `keycloak-admin-local`.

Проверить развёртывание:

При изменении ConfigMap через Helm контрольная сумма в Deployment меняется и под пересоздаётся.

## Сборка и тесты

Для сборки без Docker нужен JDK 21.

```bash
./mvnw clean verify
```

### Общие параметры приложений

Значения ниже указаны для запуска через Compose. Порты HTTP-приложений задаются через `SERVER_PORT`, значения по
умолчанию есть в таблице сервисов выше. У Notifications HTTP-порта нет.

### Front UI

| Переменная                        | Значение в Compose                              | Для чего                                            |
|-----------------------------------|-------------------------------------------------|-----------------------------------------------------|
| `GATEWAY_BASE_URL`                | `http://gateway:8081`                           | Адрес Gateway; без Docker — `http://localhost:8081` |
| `KEYCLOAK_ISSUER_URI`             | `http://keycloak.localhost:8180/realms/my-bank` | Адрес realm Keycloak                                |
| `KEYCLOAK_FRONT_UI_CLIENT_SECRET` | `front-ui-local`                                | Секрет клиента Front UI                             |

### Gateway

Использует `SERVER_PORT` со значением `8081`. Адреса сервисов задаются через `ACCOUNTS_BASE_URL`, `CASH_BASE_URL`,
`TRANSFER_BASE_URL`; по умолчанию это `http://accounts:8082`, `http://cash:8083`, `http://transfer:8084`.

### Accounts

| Переменная                                              | Значение в Compose                                                  | Для чего                             |
|---------------------------------------------------------|---------------------------------------------------------------------|--------------------------------------|
| `SPRING_DATASOURCE_URL`                                 | `jdbc:postgresql://postgres:5432/my_bank`                           | Подключение к PostgreSQL             |
| `SPRING_DATASOURCE_USERNAME`                            | `postgres`                                                          | Пользователь БД                      |
| `SPRING_DATASOURCE_PASSWORD`                            | `postgres-local`                                                    | Пароль БД                            |
| `ACCOUNTS_DATABASE_SCHEMA`                              | `accounts`                                                          | Схема таблиц Accounts и Liquibase    |
| `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI`  | `http://keycloak.localhost:8180/realms/my-bank`                     | Издатель JWT                         |
| `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_JWK_SET_URI` | `http://keycloak:8180/realms/my-bank/protocol/openid-connect/certs` | Ключи для проверки JWT               |
| `KAFKA_BOOTSTRAP_SERVERS`                               | `host.docker.internal:9092`                                         | Адрес Kafka, доступный из контейнера |
| `NOTIFICATIONS_TOPIC`                                   | `bank.notifications`                                                | Топик уведомлений                    |
| `ACCOUNTS_NOTIFICATIONS_POLL_DELAY`                     | `PT5S`                                                              | Пауза между отправками уведомлений   |

### Cash

| Переменная                                                  | Значение в Compose                                                  | Для чего                                 |
|-------------------------------------------------------------|---------------------------------------------------------------------|------------------------------------------|
| `KEYCLOAK_ISSUER_URI`                                       | `http://keycloak.localhost:8180/realms/my-bank`                     | Издатель JWT                             |
| `KEYCLOAK_JWK_SET_URI`                                      | `http://keycloak:8180/realms/my-bank/protocol/openid-connect/certs` | Ключи для проверки JWT                   |
| `KEYCLOAK_TOKEN_URI`                                        | `http://keycloak:8180/realms/my-bank/protocol/openid-connect/token` | Получение токена для запросов к сервисам |
| `CASH_ACCOUNTS_CLIENT_ID`                                   | `cash`                                                              | Клиент Keycloak                          |
| `CASH_ACCOUNTS_CLIENT_SECRET`                               | `cash-accounts-local`                                               | Секрет клиента                           |
| `SPRING_DATASOURCE_URL`                                     | `jdbc:postgresql://postgres:5432/my_bank`                           | БД журнала операций                      |
| `SPRING_DATASOURCE_USERNAME` / `SPRING_DATASOURCE_PASSWORD` | Как у Accounts                                                      | Доступ к БД                              |
| `CASH_DATABASE_SCHEMA`                                      | `cash`                                                              | Схема журнала и Liquibase                |
| `KAFKA_BOOTSTRAP_SERVERS` / `NOTIFICATIONS_TOPIC`           | Как у Accounts                                                      | Доставка уведомлений                     |
| `ACCOUNTS_BASE_URL`                                         | `http://accounts:8082`                                              | Адрес Accounts для денежных операций     |

### Transfer

| Переменная                                                  | Значение в Compose                                                  | Для чего                                 |
|-------------------------------------------------------------|---------------------------------------------------------------------|------------------------------------------|
| `KEYCLOAK_ISSUER_URI`                                       | `http://keycloak.localhost:8180/realms/my-bank`                     | Издатель JWT                             |
| `KEYCLOAK_JWK_SET_URI`                                      | `http://keycloak:8180/realms/my-bank/protocol/openid-connect/certs` | Ключи для проверки JWT                   |
| `KEYCLOAK_TOKEN_URI`                                        | `http://keycloak:8180/realms/my-bank/protocol/openid-connect/token` | Получение токена для запросов к сервисам |
| `TRANSFER_ACCOUNTS_CLIENT_ID`                               | `transfer`                                                          | Клиент Keycloak                          |
| `TRANSFER_ACCOUNTS_CLIENT_SECRET`                           | `transfer-accounts-local`                                           | Секрет клиента                           |
| `SPRING_DATASOURCE_URL`                                     | `jdbc:postgresql://postgres:5432/my_bank`                           | БД журнала операций                      |
| `SPRING_DATASOURCE_USERNAME` / `SPRING_DATASOURCE_PASSWORD` | Как у Accounts                                                      | Доступ к БД                              |
| `TRANSFER_DATABASE_SCHEMA`                                  | `transfer`                                                          | Схема журнала и Liquibase                |
| `KAFKA_BOOTSTRAP_SERVERS` / `NOTIFICATIONS_TOPIC`           | Как у Accounts                                                      | Доставка уведомлений                     |
| `ACCOUNTS_BASE_URL`                                         | `http://accounts:8082`                                              | Адрес Accounts для денежных операций     |

### Notifications

| Переменная                      | Значение в Compose          | Для чего                             |
|---------------------------------|-----------------------------|--------------------------------------|
| `NOTIFICATIONS_LOGGING_ENABLED` | `true`                      | Запись уведомлений в лог             |
| `KAFKA_BOOTSTRAP_SERVERS`       | `host.docker.internal:9092` | Адрес Kafka, доступный из контейнера |
| `NOTIFICATIONS_TOPIC`           | `bank.notifications`        | Топик уведомлений                    |
| `NOTIFICATIONS_GROUP_ID`        | `notifications`             | Постоянная группа consumer           |

### PostgreSQL

| Переменная                 | Значение в Compose           | Для чего                                      |
|----------------------------|------------------------------|-----------------------------------------------|
| `POSTGRES_DB`              | `my_bank`                    | Имя базы                                      |
| `POSTGRES_USER`            | `postgres`                   | Пользователь БД                               |
| `POSTGRES_PASSWORD`        | `postgres-local`             | Пароль БД                                     |
| `PGPASSWORD`               | Значение `POSTGRES_PASSWORD` | Пароль для команд psql                        |
| `ACCOUNTS_DATABASE_SCHEMA` | `accounts`                   | Схема Accounts                                |
| `KEYCLOAK_DB_SCHEMA`       | `keycloak`                   | Схема Keycloak                                |
| `CASH_DATABASE_SCHEMA`     | `cash`                       | Журнал Cash и служебные таблицы Liquibase     |
| `TRANSFER_DATABASE_SCHEMA` | `transfer`                   | Журнал Transfer и служебные таблицы Liquibase |

Адрес возврата после входа — `http://localhost:8080/login/oauth2/code/keycloak`, пароль демопользователей —
`bank-demo-local`. Файл realm импортируется при первом запуске.
