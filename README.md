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

Accounts, Cash и Transfer отправляют уведомления через Kafka. В Kubernetes Notifications открывает HTTP-порт для
Actuator.
Consul в проекте не используется.

Запросы на операции с наличными и переводы содержат `operationId` (UUID). Повтор с тем же идентификатором и теми же
параметрами возвращает исходный результат, изменение параметров приводит к HTTP 422. Cash и Transfer сохраняют
запрос до вызова Accounts и повторяют запрос, если его результат неизвестен. Уведомление отправляется после
подтверждения операции.

## Предварительные условия

Для запуска нужны Docker Desktop, Minikube, kubectl и Helm не ниже `3.14`. Для Maven-проверок нужен JDK 21.

Для чистой установки запустите Minikube с Kubernetes `1.37.0`:

```bash
minikube start -p my-bank --driver=docker --kubernetes-version=v1.37.0 --cpus=4 --memory=10240 \
  --ports=127.0.0.1:18080:30080,127.0.0.1:18180:30081,127.0.0.1:9092:30082,127.0.0.1:30011:30011,127.0.0.1:3000:30012,127.0.0.1:5601:30013
```

Docker публикует порты при создании профиля. Чтобы добавить порт к существующему профилю, потребуется пересоздать
локальный кластер. Перед этим сохраните нужные данные.

## Helm-чарты

Инфраструктура и приложение устанавливаются разными чартами:

| Чарт                 | Что содержит                                                                              |
|----------------------|-------------------------------------------------------------------------------------------|
| `helm/my-bank-infra` | PostgreSQL, Keycloak, Kafka, Zipkin, Prometheus, Grafana, ELK и Secret `bank-credentials` |
| `helm/my-bank`       | Сабчарты Front UI, Gateway, Accounts, Cash, Transfer и Notifications                      |

Скрипт передаёт обоим чартам общие настройки из `helm/values-shared.yaml`. Внутренний адрес Kafka задан в
`global.kafka.bootstrapServers`. Если меняете имя Kafka-кластера, обновите и этот адрес.
Основной топик задан в `global.kafka.topic`, а DLT — в `global.kafka.deadLetterTopic`.
Инфраструктурный чарт создаёт оба топика, а Notifications использует те же имена. Группа потребителей Notifications
остаётся
`notifications`, поэтому при обновлении сервиса он продолжает читать с сохранённой позиции в том же кластере и топике.

Поды загружают настройки из ConfigMaps как `application-kubernetes.yaml` вместе с профилем `kubernetes`.
Приложение использует Secret `bank-credentials`, который создаёт инфраструктурный чарт в том же namespace.

Образ, диск и создаваемые схемы PostgreSQL заданы в `helm/my-bank-infra/charts/postgres/values.yaml`; образ
Keycloak — в `helm/my-bank-infra/charts/keycloak/values.yaml`. Общие пароли и client secrets находятся в
`global.credentials` файла `helm/my-bank-infra/values.yaml`. При изменении схемы сервиса также обновите список
`postgres.schemas` инфраструктурного чарта.

Для Compose realm находится в `keycloak/my-bank-realm.json`, для Kubernetes — прямо в
`helm/my-bank-infra/charts/keycloak/templates/configmap.yaml`. При изменении клиентов, scopes или демопользователей
обновите оба файла. В Helm client secrets и адрес фронта подставляются непосредственно из `global.credentials` и
`global.frontUiUrl`.

Импорт создаёт отсутствующий realm; существующий realm повторный импорт не обновляет.
При смене адреса Front UI в существующем realm обновите настройки клиента `front-ui` в Keycloak.
В `Valid redirect URIs` укажите `<адрес Front UI>/login/oauth2/code/keycloak`, в `Valid post logout redirect URIs` —
`<адрес Front UI>/`.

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

После сборки и загрузки образов запустите установку из корня проекта в том же терминале, где задан `IMAGE_TAG`.

```bash
./scripts/deploy-kubernetes.sh "$IMAGE_TAG"
```

Чтобы сразу после установки запустить Helm-тест, используйте флаг '--run-test`.

Скрипт создаёт namespace `dev` и по умолчанию устанавливает Strimzi `1.3.1`, совместимую с Kafka `4.3.2`.
Затем он устанавливает чарт `my-bank-infra`. При первой установке PostgreSQL запускается перед Keycloak.
Скрипт ждёт статуса `Ready` у `bank-kafka`, обоих топиков и `bank.notifications.dlt`. После этого он
устанавливает чарт `my-bank` с микросервисами. Адрес Kafka внутри Kubernetes — `bank-kafka-kafka-bootstrap:9092`.

Front UI и Keycloak доступны браузеру через NodePort и порты, опубликованные Minikube. Публичные адреса Front UI
и Keycloak в `helm/values-shared.yaml` задают redirect URI и issuer. Для серверных запросов микросервисы используют
внутренний адрес Keycloak `http://keycloak:8180`.

- [Банк](http://localhost:18080/account): `ivanov` и `petrov`, пароль `bank-demo-local`.
- [Keycloak](http://keycloak.localhost:18180/admin/): `admin`, пароль `keycloak-admin-local`.

Посмотреть состояние приложения, Kafka и топиков:

```bash
kubectl --context my-bank -n dev get pods,kafka,kafkatopic
```

При изменении ConfigMap через Helm контрольная сумма в Deployment меняется и под пересоздаётся.

### Kafka для Docker Compose

Compose подключается к Kafka из Minikube через `host.docker.internal:9092`. Этот адрес ведёт на опубликованный
NodePort единственного брокера. Kafka возвращает тот же адрес клиентам в своих метаданных.
Если поменяли имена топиков в `helm/values-shared.yaml`, передайте их при запуске Compose через
`NOTIFICATIONS_TOPIC` и `NOTIFICATIONS_DLT_TOPIC`.
При смене опубликованного порта задайте новый адрес в `KAFKA_BOOTSTRAP_SERVERS`.

### Трейсы в Zipkin

В Minikube приложения отправляют трейсы через внутренний Service `zipkin`.
Для профиля с пробросом порта из команды установки интерфейс доступен
на [localhost:30011](http://localhost:30011/zipkin/).
В Docker Compose откройте [localhost:9411](http://localhost:9411/zipkin/).

В Zipkin выберите сервис `front-ui` и найдите трейс после успешного перевода.
В одном трейсе видны запросы через Gateway и Transfer в Accounts, SQL-запросы,
а после фоновой отправки — спаны Kafka и Notifications.

В Minikube настройки адреса коллектора и доли записываемых трейсов находятся в
`global.zipkin` файла `helm/values-shared.yaml`. Для демонстрации Minikube и Compose записывают все трейсы.
Zipkin хранит их в памяти, поэтому после его перезапуска история очищается.

### Метрики в Prometheus и Grafana

В Kubernetes Prometheus собирает метрики шести приложений через внутренний порт `9091`. Метка `application`
соответствует имени сервиса.

Если профиль создан командой из README, откройте [дашборд Grafana](http://localhost:3000/d/my-bank). Minikube
направляет запросы с `localhost:3000` на NodePort `30012`. Для первого входа используйте `admin` / `admin`.
На дашборде можно выбрать сервис и посмотреть HTTP, JVM, Kafka, Hikari и бизнес-метрики.

Чтобы увидеть бизнес-метрики, попробуйте снять или перевести сумму выше остатка. Три отдельных отказа перевода за пять
минут активируют правило **Three Rejected Transfers** в Grafana. HTTP-панели основаны на
[Spring Boot Observability, ревизия 2](https://grafana.com/grafana/dashboards/17175-spring-boot-observability/).

### Логи в Kibana

Приложения пишут в stdout в стандартном текстовом формате Spring Boot. В профиле `kubernetes` аппендер Logback
отправляет JSON-записи по TCP в `logstash:5000`. Logstash сохраняет их в индексах Elasticsearch `my-bank-logs-*`.
В локальном стенде Elasticsearch хранит данные во временном томе пода.

Если профиль Minikube создан командой из README, откройте
[My Bank Log Events в Kibana](http://localhost:5601/app/discover#/view/my-bank-log-events).
Minikube направляет запросы с `localhost:5601` на NodePort `30013`. Helm создаёт поиск на основе представления **My Bank
Logs** с полем времени `@timestamp`.
В строке поиска можно указать `service: cash and level: WARN` или найти записи всех сервисов по `traceId` из Zipkin.

В задании требуется отправлять логи напрямую, однако надежнее будет писать их в файл и отправлять side-car Fluent Bit в
Elasticsearch. Так мы соблюдем принцип единой ответственности и сможем увидеть логи уже попавшие в stdout, после
аварийной остановки JVM.

## Сборка и тесты

Для сборки без Docker нужен JDK 21. Команду запустите из корня проекта.

```bash
./mvnw clean verify
```

Для проверки развёрнутого приложения запустите Helm-тест. Он проверит доступность Deployment, наличие основного
топика и DLT, отправит контрольное событие и найдёт его в журнале Notifications.

```bash
helm test my-bank-app --kube-context my-bank -n dev --logs --timeout 5m
kubectl --context my-bank -n dev logs job/my-bank-app-smoke -c verify
```

### Проверка тома Kafka

В тестовом профиле `my-bank-test` запустите Helm-тест выше с этим контекстом и запишите `SMOKE_EVENT_ID` из журнала.
Команды ниже используют стандартные имена кластера Kafka и топика.

```bash
kubectl --context my-bank-test -n dev get pod/bank-kafka-dual-role-0 pvc/data-bank-kafka-dual-role-0 \
  -o 'custom-columns=NAME:.metadata.name,UID:.metadata.uid,CLAIM:.spec.volumes[*].persistentVolumeClaim.claimName'
kubectl --context my-bank-test -n dev delete pod bank-kafka-dual-role-0
kubectl --context my-bank-test -n dev wait --for=create pod/bank-kafka-dual-role-0 --timeout=2m
kubectl --context my-bank-test -n dev wait --for=condition=Ready pod/bank-kafka-dual-role-0 --timeout=5m
kubectl --context my-bank-test -n dev get pod/bank-kafka-dual-role-0 pvc/data-bank-kafka-dual-role-0 \
  -o 'custom-columns=NAME:.metadata.name,UID:.metadata.uid,CLAIM:.spec.volumes[*].persistentVolumeClaim.claimName'
```

У пода должен быть новый UID, а у подключённого PVC — прежний. Команда ниже читает записи из топика. Найдите среди них
событие с сохранённым ID. Чтение завершится через 5 секунд без новых сообщений.

```bash
kubectl --context my-bank-test -n dev exec bank-kafka-dual-role-0 -c kafka -- \
  /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server bank-kafka-kafka-bootstrap:9092 \
  --topic bank.notifications --from-beginning --timeout-ms 5000 --consumer-property enable.auto.commit=false
```

Повторите Helm-тест в этом профиле, чтобы проверить обработку нового события.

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
| `NOTIFICATIONS_DLT_TOPIC`       | `bank.notifications.dlt`    | Топик сообщений с ошибками           |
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
