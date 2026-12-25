# Сервер «Сочтёмся»

Сервер хранит участников, аккаунты, события, активности и расходы. Сумму можно разделить между выбранными участниками поровну, по весам или заданными суммами. По расходам события можно получить доли, балансы и план переводов.

## Запуск через Docker Compose

Нужен Docker с Compose. Команды этого раздела выполняются из корня репозитория, где лежит compose.yaml.

На Mac с установленным Homebrew Docker Desktop можно установить так:

```sh
brew install --cask docker-desktop
open -a Docker
```

В окне Docker нужно завершить первый запуск и дождаться готовности. После этого проверить подключение к серверу Docker и наличие Compose:

```sh
docker version
docker compose version
```

[Установка через Homebrew](https://formulae.brew.sh/cask/docker-desktop), [инструкция Docker для macOS](https://docs.docker.com/desktop/setup/install/mac-install/).

1. Скопировать пример настроек:

```sh
cp .env.example .env
```

2. В .env заполнить DB_PASSWORD и ADMIN_PASSWORD. Пароль аккаунта ADMIN должен содержать от 15 до 128 символов. Остальные ADMIN_... задают логин, email, имя и фамилию первого администратора. Настоящие пароли остаются в локальном .env, который исключён из Git.
3. Собрать и запустить приложение:

```sh
docker compose up -d --build
curl --fail --retry 15 --retry-connrefused --retry-delay 1 http://localhost:8080/health
```

Ответ готового сервера:

```json
{"status":"UP"}
```

Compose поднимает api, settlement, PostgreSQL и Kafka. REST API доступен на localhost:8080. Сервис settlement рассчитывает план переводов по gRPC. Kafka доставляет записи о расходах и документах в ленту события. PostgreSQL доступна приложению как db:5432, а IDE на Mac как localhost:15432. API ждёт готовности базы и Kafka, применяет миграции Flyway и начинает принимать запросы. Оба приложения работают без прав root.

Первый User с ролью ADMIN создаётся только при отсутствии User в базе. Смена ADMIN_PASSWORD в .env после этого не изменит пароль существующего User. Параметры ADMIN_... нужны Compose и при последующих запусках, поэтому их нужно оставить заполненными.

Посмотреть состояние и журнал приложения:

```sh
docker compose ps
docker compose logs api
```

Остановить окружение с сохранением базы:

```sh
docker compose down
```

Данные PostgreSQL и Kafka сохраняются в томах postgres_data и kafka_data. Повторный docker compose up -d использует прежние данные. После перезапуска приложения нужно войти заново, поскольку сессии хранятся в памяти процесса.

При остановке API отвечает на новые запросы кодом 503 и даёт начатым запросам до 12 секунд на завершение. Затем сервер останавливает Kafka-обработчики и закрывает подключения. Записи, которые ещё ждут отправки в Kafka, остаются в PostgreSQL и обрабатываются после следующего запуска.

## Настройки

| Переменная       | Для чего нужна                                                                                                                                    |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------------------------- |
| DB_URL           | JDBC-адрес PostgreSQL для Flyway. Сервер преобразует его в параметры подключения R2DBC. В Compose по умолчанию jdbc:postgresql://db:5432/squareup |
| DB_MIGRATIONS    | auto определяет набор миграций по истории Flyway. При прямом запуске можно указать current или legacy. По умолчанию auto                          |
| DB_USER          | Пользователь PostgreSQL. В Compose по умолчанию squareup                                                                                          |
| DB_PASSWORD      | Пароль пользователя PostgreSQL, обязателен                                                                                                        |
| SERVER_HOST      | Адрес сервера. Для запуска JVM по умолчанию 127.0.0.1, внутри контейнера 0.0.0.0                                                                  |
| SERVER_PORT      | Порт приложения, по умолчанию 8080                                                                                                                |
| SESSION_SECONDS  | Срок сессии в секундах, по умолчанию 3600                                                                                                         |
| COOKIE_SECURE    | true для HTTPS. В примере Compose false для локального HTTP; при прямом запуске по умолчанию true                                                 |
| LOG_LEVEL        | Уровень журналирования: TRACE, DEBUG, INFO, WARN, ERROR или OFF. По умолчанию INFO                                                                |
| ADMIN_LOGIN      | Логин первого User с ролью ADMIN                                                                                                                  |
| ADMIN_EMAIL      | Email первого User с ролью ADMIN                                                                                                                  |
| ADMIN_PASSWORD   | Пароль первого User с ролью ADMIN                                                                                                                 |
| ADMIN_FIRST_NAME | Имя его Participant                                                                                                                               |
| ADMIN_LAST_NAME  | Фамилия его Participant                                                                                                                           |

DB_USER относится к PostgreSQL. Аккаунты User и их роли USER и ADMIN хранятся в приложении отдельно.

Для запуска без контейнера нужны JDK 17 или новее и доступная PostgreSQL. Из папки server можно выполнить ./gradlew run, предварительно передав переменные окружения. JVM сама не читает .env. В IDE их нужно задать в конфигурации запуска. DB_URL должен указывать на доступную этому процессу базу, например на localhost при отдельной локальной PostgreSQL.

## Как устроены данные и права

Participant хранит имя, фамилию и историю участия. User содержит данные для входа и ссылается на один Participant. Participant может существовать без User и участвовать в событиях и расходах.

Зарегистрироваться можно по UUID существующего Participant, у которого ещё нет User. Регистрация не выполняет вход автоматически. Перепривязка занятого Participant и восстановление доступа пока не реализованы.

User с ролью USER может читать и изменять свой аккаунт, имя и фамилию своего Participant. Он видит свои события, включая события, из которых вышел. Текущий участник Event может менять событие и любые его расходы, добавлять и исключать участников. После выхода остаётся доступ к просмотру прежнего события, его расходов и расчёта.

ADMIN управляет всеми объектами с сохранением бизнес-ограничений. Ему не требуется входить в состав Event. У каждого Event должен оставаться хотя бы один текущий Participant, связанный с User. У Expense должен оставаться хотя бы один зарегистрированный Participant среди автора, плательщика и должников. Последнего ADMIN нельзя удалить или понизить до USER.

При создании Event обычный User автоматически добавляется в его состав. ADMIN может передать participantIds и создать событие без своего Participant. В этом случае в переданном составе должен быть зарегистрированный Participant.

Автор Expense определяется по текущему User. Плательщик может отличаться от автора. При создании плательщик и все должники должны состоять в Event. ADMIN может быть автором расхода вне состава Event.

Выход из Event сохраняет существующие расходы и доли. При изменении суммы Expense прежний должник участвует в пересчёте, даже если уже вышел из Event. Добавлять новых должников и нового плательщика можно из текущего состава Event. Удаление должника из Expense убирает этот расход из его истории, если у Participant больше нет роли автора или плательщика.

При отмене расход исключается из расчёта, а его изменения остаются в истории. Event с действующими расходами удалить нельзя. Participant нельзя удалить, пока на него ссылаются User, события или расходы. Удаление User сохраняет Participant и его историю, но отклоняется, если нарушит ограничения зарегистрированного участия.

## HTTP API

Общий префикс маршрутов приложения: /square-up. Маршрут проверки готовности /health находится отдельно. Название /api не является обязательным.

Тела запросов передаются как application/json. UUID передаются строками, деньги целыми копейками. Например, amountKopecks: 101 означает 1 рубль 1 копейку. Допустимая сумма одного расхода: от 1 до 4294967295 копеек.

POST создаёт объект или выполняет вход и выход. PATCH изменяет указанные поля существующего объекта. PUT добавляет связь между существующими Event и Participant. Отсутствующие поля и null в необязательных полях PATCH оставляют прежние значения. Неизвестные поля отклоняются: изменить authorId и eventId расхода через PATCH нельзя.

Для изменения расхода укажи expectedVersion в JSON, для отмены передай его в query-параметре запроса DELETE. Возьми значение из поля version прочитанного расхода. Если с тех пор версию изменил другой запрос, API ответит 409. Прочитай актуальную запись перед повторной отправкой.

После входа сервер отправляет cookie squareup_session. Браузер или HTTP-клиент с поддержкой cookie передаёт её в следующих запросах. Cookie имеет HttpOnly и SameSite=Strict. Пароль и роль в ней не хранятся. Изменяющие запросы с Origin другого сайта отклоняются, формы вместо JSON не принимаются. Отдельный клиент на другом origin пока не поддерживается.

Создание возвращает 201, чтение и изменение 200, удаление и выход 204. Списки возвращаются JSON-массивами и содержат все записи, доступные текущему User.

Доступ «участник» означает User, чей Participant входит в Event. Доступ «просмотр Event» также включает бывшего участника. ADMIN имеет доступ ко всем событиям.

Полный список маршрутов, права, поля запросов, примеры и ответы доступны в Swagger UI. Описание API хранится в одном файле и обновляется вместе с маршрутами.

## Демонстрация через Swagger UI

После запуска открой http://localhost:8080/swagger. При другом SERVER_PORT используй свой порт. Подписка IDE и отдельный HTTP-клиент не нужны.

Swagger UI подключён модулем ktor-server-swagger. Файл openapi/documentation.json описывает параметры, тела запросов, ответы и права для всех 51 операции.

Плагин по умолчанию загружает готовые ресурсы Swagger UI с unpkg.com, поэтому при открытии страницы нужен интернет. Само описание API доступно по http://localhost:8080/swagger/documentation.json.

Раскрой нужный эндпоинт, нажми Try it out, заполни параметры и JSON, затем Execute. Swagger покажет HTTP-статус, тело ответа и заголовки. Описания маршрутов написаны по-русски.

Основной сценарий демонстрации:

1. В POST /square-up/auth/login укажи login и password первого ADMIN из своего .env. Браузер сохранит cookie и будет отправлять её в следующие запросы к этому серверу. Вручную вводить cookie в Authorize не нужно.
2. Выполни GET /square-up/users/me и скопируй participantId своего User.
3. Создай Event через POST /square-up/events: укажи name и скопированный UUID в participantIds. Для ADMIN состав нужно задать явно. Сохрани id созданного Event.
4. Через POST /square-up/events/{eventId}/participants создай второго Participant без аккаунта. Скопируй его id.
5. Через POST /square-up/events/{eventId}/expenses создай Expense на 101 копейку. В payerId укажи свой Participant, в debtorIds оба UUID. Сохрани id расхода.
6. Выполни GET /square-up/events/{eventId}/calculation. Две доли должны дать 101 копейку, перевод должен погасить долг второго Participant.
7. Измени название Expense через PATCH с его expectedVersion. Прочитай Expense снова и сравни shares с прежним значением.
8. Покажи ошибки: нулевая сумма возвращает 400, удаление Event с расходами возвращает 409, запрос своего User после POST /square-up/auth/logout возвращает 401.

Для регистрации ADMIN сначала создаёт свободного Participant через POST /square-up/participants. Затем POST /square-up/auth/register создаёт User по этому UUID. После регистрации нужно отдельно выполнить вход. Повторный вход другим User заменяет текущую сессию браузера.

Остальные маршруты доступны на той же странице: CRUD аккаунтов, профилей, событий и расходов, смена роли, состав Event и история Participant. Действуют обычные права приложения. Смена пароля, роли или перезапуск приложения требуют повторного входа.

Для проверки хранения после перезапуска войди заново и прочитай прежние объекты по сохранённым UUID. Доли и расчёт должны остаться прежними. При изменении маршрутов или HTTP-моделей обновляй описание OpenAPI.

## Код и проверки

Команды из папки server:

```sh
./gradlew build
./gradlew ktlintCheck
./gradlew :installDist :settlement-service:installDist
```

Тесты запускают отдельную настоящую PostgreSQL и не обращаются к рабочей базе. Проверяют доменные правила, CRUD, права, вход, историю, точность долей, откат, конкурирующие транзакции и HTTP. ServerProcessTest также проверяет запуск Netty и сохранность данных после перезапуска. Файл db/broken/V1__broken_migration.sql намеренно содержит ошибку для проверки отката миграции.

Сервисы собираются вручную в ServerRuntime. Обычный путь запроса: Routes -> Service -> TransactionManager -> Repository -> Domain. Routes преобразует JSON, Service проверяет права и выполняет сценарий, Domain проверяет бизнес-правила. Репозитории сохраняют результат в PostgreSQL. Ответ преобразуется в HTTP-модель.

Каждая попытка сценария выполняется в одной транзакции SERIALIZABLE. Все изменения сохраняются вместе или откатываются. При конфликте сериализации или взаимной блокировке сервер повторяет создание расхода и операции загрузки документа до двух раз. Неустранённый конфликт и конфликт версии возвращаются с кодом 409. По умолчанию запросы используют R2DBC. В ServerRuntime параметр storageMode позволяет вручную выбрать JDBC. Связи загружаются явно, повторное чтение UUID внутри транзакции возвращает актуальную версию объекта. История Participant читается из связей событий и расходов.

По умолчанию режим auto определяет исходную схему по истории Flyway. Для новой базы применяются миграции из db/migration. Если в базе уже применена V1__initial_schema.sql, Flyway проверяет её по сохранённому файлу из db/legacy и применяет последующие миграции. Существующие данные сохраняются.

Money хранит копейки отдельной суммы в UInt. Общие суммы и знаковые балансы используют Long. Доли сохраняются в базе, поэтому восстановление и изменение названия не распределяют копейки заново.

| Библиотека                                | Назначение                                                                                              |
| ----------------------------------------- | ------------------------------------------------------------------------------------------------------- |
| Ktor, Netty, kotlinx.serialization        | HTTP, JSON и cookie                                                                                     |
| ktor-server-swagger                       | Готовый интерфейс для проверки API                                                                      |
| PostgreSQL R2DBC                          | Основное выполнение SQL без ожидания ответа БД на потоке запроса                                        |
| pgJDBC, HikariCP                          | Альтернативный режим JDBC и подключение Flyway                                                          |
| Flyway                                    | Версии SQL-миграций, применение при запуске                                                             |
| Logback                                   | Сообщения библиотек и непредвиденные ошибки с уровнем LOG_LEVEL; отдельного журнала каждого запроса нет |
| kotlin.test, JUnit 5, Embedded PostgreSQL | Автоматические проверки и отдельная тестовая база                                                       |

## Карта кода

| Где искать                                                                                                                                                                                                                                                                | Для чего нужно и кто вызывает                                                                                                              |
| ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------ |
| [Main.kt](src/main/kotlin/squareup/Main.kt)                                                                                                                                                                                                                               | Точка входа JVM: читает настройки, создаёт ServerRuntime, запускает Netty                                                                  |
| [ServerConfiguration.kt](src/main/kotlin/squareup/config/ServerConfiguration.kt), [AdminConfiguration.kt](src/main/kotlin/squareup/AdminConfiguration.kt)                                                                                                                 | Main читает через них настройки сервера, БД и первого ADMIN                                                                                |
| [ServerRuntime.kt](src/main/kotlin/squareup/bootstrap/ServerRuntime.kt)                                                                                                                                                                                                   | Main собирает здесь режим хранения, репозитории, сессии и сервисы; при завершении закрывает ресурсы базы                                   |
| [logback.xml](src/main/resources/logback.xml)                                                                                                                                                                                                                             | Logback читает формат и уровень журналов                                                                                                   |
| [domain/user](domain/src/main/kotlin/squareup/domain/user)                                                                                                                                                                                                                | Participant, User и UserRole; сервисы и репозитории создают, изменяют и восстанавливают профили и аккаунты                                 |
| [Event.kt](domain/src/main/kotlin/squareup/domain/event/Event.kt)                                                                                                                                                                                                         | EventService и репозитории работают с составом события, историей и UUID расходов                                                           |
| [Expense.kt](domain/src/main/kotlin/squareup/domain/expense/Expense.kt)                                                                                                                                                                                                   | ExpenseService и репозитории создают и меняют расход; Event, Participant и Money проверяют связи и доли                                    |
| [Money.kt](domain/src/main/kotlin/squareup/domain/money/Money.kt)                                                                                                                                                                                                         | Expense делит сумму и выполняет арифметику с проверками диапазона                                                                          |
| [domain/event](domain/src/main/kotlin/squareup/domain/event)                                                                                                                                                                                                              | EventService вызывает SettlementCalculator; Balance и Transfer описывают результат расчёта                                                 |
| [domain/exception](domain/src/main/kotlin/squareup/domain/exception)                                                                                                                                                                                                      | Event сообщает об исключении последнего зарегистрированного Participant                                                                    |
| [application/account](application/src/main/kotlin/squareup/application/account)                                                                                                                                                                                           | AccountRoutes вызывает AccountService для регистрации и входа; UserCreation используется также UserService                                 |
| [application/user](application/src/main/kotlin/squareup/application/user), [participant](application/src/main/kotlin/squareup/application/participant)                                                                                                                    | Соответствующие Routes вызывают сервисы CRUD; модели передают результаты без хешей паролей                                                 |
| [application/event](application/src/main/kotlin/squareup/application/event), [expense](application/src/main/kotlin/squareup/application/expense)                                                                                                                          | Routes вызывают сценарии событий, состава, расходов и расчёта; сервисы используют domain и репозитории                                     |
| [application/security](application/src/main/kotlin/squareup/application/security)                                                                                                                                                                                         | Сервисы вызывают AccessPolicy, SessionManager и PasswordHasher; Pbkdf2PasswordHasher реализует хеширование                                 |
| [application/repository](application/src/main/kotlin/squareup/application/repository), [transaction](application/src/main/kotlin/squareup/application/transaction)                                                                                                        | Контракты хранения и транзакций для сервисов; реализуются в persistence                                                                    |
| [application/validation](application/src/main/kotlin/squareup/application/validation), [exception](application/src/main/kotlin/squareup/application/exception)                                                                                                            | Сервисы проверяют входные данные и сообщают ошибки, API переводит их в HTTP-статусы                                                        |
| [persistence](persistence/src/main/kotlin/squareup/persistence)                                                                                                                                                                                                           | DatabaseConfig задаёт настройки, R2dbcDatabase выполняет основные транзакции, JdbcDatabase и JdbcTransactionManager остаются альтернативой |
| [persistence/repository](persistence/src/main/kotlin/squareup/persistence/repository)                                                                                                                                                                                     | Реализации R2DBC и JDBC загружают доменные объекты и сохраняют строки и связи                                                              |
| [миграции](persistence/src/main/resources/db/migration)                                                                                                                                                                                                                   | Flyway создаёт таблицы, внешние ключи и ограничения в V1, V2 и V3; исходная V1 хранится в db/legacy                                        |
| [api](api/src/main/kotlin/squareup/api)                                                                                                                                                                                                                                   | configureSquareUpApi подключает плагины и маршруты; ApiServices передаёт сервисы, AccountSessions работает с cookie                        |
| [api/http](api/src/main/kotlin/squareup/api/http)                                                                                                                                                                                                                         | Маршруты используют разбор UUID и сумм; HttpConfiguration подключает обработку ошибок                                                      |
| [api/account](api/src/main/kotlin/squareup/api/account), [user](api/src/main/kotlin/squareup/api/user), [participant](api/src/main/kotlin/squareup/api/participant), [event](api/src/main/kotlin/squareup/api/event), [expense](api/src/main/kotlin/squareup/api/expense) | Routes связывают HTTP с сервисами; Models описывают JSON и преобразования                                                                  |
| [documentation.json](api/src/main/resources/openapi/documentation.json)                                                                                                                                                                                                   | Swagger читает описание API; общие ответы и параметры вынесены в components                                                                |
| src/test каждого модуля                                                                                                                                                                                                                                                   | Тесты соответствующего слоя; DomainFixtures содержит общую подготовку доменных объектов, TestDatabase запускает отдельную PostgreSQL       |
| [build.gradle.kts](build.gradle.kts), build.gradle.kts модулей, [settings.gradle.kts](settings.gradle.kts), [libs.versions.toml](gradle/libs.versions.toml)                                                                                                               | Gradle собирает модули, запускает тесты и подключает зависимости                                                                           |
| gradlew, gradlew.bat, gradle/wrapper                                                                                                                                                                                                                                      | Запускают согласованную версию Gradle на macOS, Linux и Windows                                                                            |
| [Dockerfile API](Dockerfile), [Dockerfile settlement](settlement-service/Dockerfile), [compose.yaml](../compose.yaml)                                                                                                                                                     | Сборка и запуск сервисов вместе с PostgreSQL и Kafka                                                                                       |
| [.env.example](../.env.example), [.gitignore](../.gitignore)                                                                                                                                                                                                              | Шаблон настроек и исключения локальных секретов, настроек IDE, кешей и результатов сборки                                                  |
| [README проекта](../README.md), client/.gitkeep                                                                                                                                                                                                                           | Идея и бизнес-правила проекта; пустая папка будущего клиента                                                                               |

API поддерживает активности, оплату за другого участника, предварительный расчёт, фиксацию и корректировку переводов. В событии доступны чат и документы с ограничением доступа. Клиент может повторить отправку с тем же clientId и возобновить загрузку файла с пропущенной части.
