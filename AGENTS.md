# Работа с mcp-postgres

## Структура проекта

Сервер на Java 25 и Spring Boot предоставляет инструменты PostgreSQL по MCP через `stdio`.
Клиент запускает процесс и обменивается с ним сообщениями JSON-RPC. Выводите в
`stdout` только сообщения протокола. Для диагностики используйте файловое логирование Logback.

- Код находится в `src/main/java/by/sadovnick/`. Точка входа — `McpPostgresApplication`.
- `PostgresTools` регистрирует инструменты, `JdbcConfiguration` и `JdbcProperties` задают профиль.
  `ConnectionFactory` открывает соединения, `MetadataService` читает метаданные,
  `QueryService` выполняет SQL, `ResultFormatter` формирует JSON и Markdown.
- Транспорт и логирование задают `application.properties` и `logback-spring.xml` в `src/main/resources/`.
- Зависимости и упаковку задавайте в `build.gradle`, версии Spring Boot и Spring AI в `gradle.properties`.
  Используйте BOM Spring Boot для PostgreSQL JDBC и BOM Spring AI для MCP.

## Сборка и запуск

Выполняйте команды из корня проекта с JDK 25 и Gradle Wrapper.

- `./gradlew clean build` собирает исполняемый JAR в `build/` и копирует его в корень.
  Git отслеживает корневой JAR. После сборки проверьте `git status --short`, чтобы
  отличить изменения исходников от обновления бинарного файла.
- `./gradlew bootJar` собирает кандидат в `build/` и оставляет корневой JAR без изменений.
- `./gradlew test` запускает JVM-тесты без БД. Новые тесты на JUnit Jupiter размещайте
  в `src/test/java/by/sadovnick/`.
- `./gradlew postgresTest` проверяет семь инструментов на локальной БД. Нужны доступная
  таблица и `jdbc.max_long_data=100`. По умолчанию тест использует JAR из `build/`.
  Для проверки корневой копии задайте `MCP_JAR`, для отдельного файла стендов — `MCP_CONFIG`.

Для локальной проверки убедитесь, что PostgreSQL запущен. В секции `spring.config.activate.on-profile=local`
файла `stands.properties` задайте `jdbc.url`, `jdbc.user` и `jdbc.password`.
Для каждого стенда используйте явный профиль. Не добавляйте общие значения подключения
вне секций. Разделяйте секции строкой `#---`. Файл исключён из Git. Не публикуйте пароли в примерах и логах.

```bash
bash run.sh -Dspring.profiles.active=local -Dspring.config.additional-location=file:./stands.properties \
  -jar mcp-postgres-1.0.0-runner.jar
```

При изменении версии проекта подставьте имя собранного JAR. Скрипт `run.sh` удаляет
предыдущий `jdbc-server.log` перед запуском. После запуска сервер ждёт ввод от клиента.

## Контракт MCP

Сохраняйте внешние имена инструментов, аргументы и форматы ответов при рефакторинге.
Задавайте имена через `@McpTool` и проверяйте имена параметров `@McpToolParam`
в реальном ответе `tools/list`. Два инструмента с `max_rows` используют явные схемы
`SyncToolSpecification`. Параметры подключения `user`, `password` и `url` необязательны.

| Инструмент | Поведение |
| --- | --- |
| `jdbc_get_schemas` | Возвращает имена схем. |
| `jdbc_get_tables` | Показывает таблицы в `schema` или во всех схемах. |
| `jdbc_filter_table_names` | Ищет подстроку `q` в имени таблицы с учётом регистра. |
| `jdbc_describe_table` | По `table` и необязательной `schema` возвращает столбцы и ключи. Для отсутствующей таблицы возвращает `{}`. |
| `jdbc_execute_query` | Возвращает JSON-массив строк. По умолчанию `max_rows=100`. |
| `jdbc_execute_query_md` | Возвращает Markdown-таблицу с тем же лимитом. |
| `jdbc_query_database` | Возвращает все строки в JSON. Для больших выборок указывайте `LIMIT` в SQL. |

В результатах SQL все значения, кроме `NULL`, передаются как строки. SQL `NULL` становится
`null` в JSON и пустой ячейкой в Markdown. Настройка `jdbc.max_long_data` ограничивает
длину значения одной ячейки, по умолчанию до 100 символов.

## JDBC и диагностика

- `withConnection` открывает отдельное соединение на каждый вызов инструмента.
  Не распределяйте одну транзакцию между несколькими вызовами MCP.
- Для описания таблицы используйте `connection.getMetaData()` (`DatabaseMetaData`).
  Для заголовков результата используйте `rows.getMetaData()` (`ResultSetMetaData`).
  При изменении форматирования проверьте псевдонимы и пустую выборку, например
  `SELECT 1 AS "bundleId" WHERE FALSE`. В JSON ожидается `[]`, в Markdown — заголовок
  `bundleId` и разделитель.
- `runQuery` вызывает `Statement.executeQuery()` и ожидает набор строк. В примерах
  изменения данных используйте `RETURNING`. Область обновления задаёт `WHERE`.
  Лимит `max_rows` применяется при форматировании и не ограничивает число изменённых строк.
- Для подробного журнала передайте `-Dlogging.level.by.sadovnick=DEBUG` перед `-jar`.
  Связывайте события по `[call=N]` в `jdbc-server.log`. Этот номер назначает сервер
  независимо от JSON-RPC `id`. Не выводите SQL, данные строк и параметры подключения в журнал.
- В [DISCRIBE.md](DISCRIBE.md#jdbc-metadata) разобраны вызовы и реальные запросы pgJDBC.
  При обновлении драйвера учитывайте, что SQL и число обращений к каталогам зависят
  от версии и кэша соединения. Трассировка `Bind` может содержать значения параметров.

## Проверка изменений

После изменений кода или сборки проверьте собранный JAR через MCP-клиент.
Для локальной проверки используйте запросы только на чтение. Сервер сам не
ограничивает SQL режимом чтения.

При ручной проверке отправляйте по одной строке в stdin. Дождитесь ответа на
`initialize` перед отправкой уведомления. Само уведомление не требует ответа.
Сверьте список инструментов из `tools/list` с таблицей выше.

```jsonl
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"local-check","version":"1"}}}
{"jsonrpc":"2.0","method":"notifications/initialized"}
{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}
{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"jdbc_execute_query","arguments":{"query":"SELECT 1 AS ok"}}}
```

В ответе с `id=3` поле `result.content[0].text` должно содержать `[{"ok":"1"}]`.
При изменениях общей логики проверьте все семь инструментов. Включите в проверку
метаданные доступной таблицы, `max_rows`, пустую выборку и `NULL`.
Проверьте, что `SELECT 1 / 0` возвращает
`isError: true`, а следующий `SELECT 1` в той же сессии проходит.

## Стиль и ревью

Используйте UTF-8, отступ в четыре пробела и открывающую скобку на строке объявления.
Именуйте классы в PascalCase, методы и переменные в lowerCamelCase. Переиспользуйте
`withConnection` и `runQuery`, закрывайте JDBC-ресурсы через try-with-resources.

В сообщении коммита кратко опишите действие. В PR укажите изменение поведения,
связанные задачи и выполненные проверки. При изменении контракта приложите пример
MCP-запроса и ответа без учётных данных.
