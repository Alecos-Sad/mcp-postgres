# mcp-postgres

MCP-сервер для PostgreSQL на Java 25 и Spring Boot с Spring AI MCP Server. Через него MCP-клиент может
посмотреть схемы и таблицы, узнать типы столбцов и связи между таблицами,
выполнить SQL-запрос и получить результат в JSON или Markdown.

Клиент запускает сервер как дочерний процесс и обменивается с ним сообщениями
JSON-RPC через стандартные потоки ввода и вывода (`stdio`). Сервер подключается
к PostgreSQL по JDBC при каждом вызове инструмента. HTTP-порт для MCP не нужен.

[Сборка](#сборка) · [Подключение к БД](#подключение-к-бд) · [Запуск](#запуск) · [Примеры](#примеры-вызова-инструментов) · [Диагностика](#диагностика)

## Сборка

Понадобятся JDK 25 и Bash. В проект входит Gradle Wrapper. Для выполнения
запросов нужен доступ к запущенному PostgreSQL.

В корне проекта проверьте версию Java и запустите чистую сборку.

```bash
java -version
./gradlew clean build
```

Gradle скопирует `mcp-postgres-1.0.0-runner.jar` из `build/` в корень проекта.
Если вы меняли версию в [build.gradle](build.gradle), используйте новое имя файла
при запуске. Версии Spring Boot и Spring AI задаются в [gradle.properties](gradle.properties).

Для проверки кандидата выполните `./gradlew bootJar`. Задача создаёт исполняемый
JAR в `build/` со всеми зависимостями, включая драйвер PostgreSQL. Корневая копия
обновляется при успешном выполнении `./gradlew build`. Для переноса сервера
понадобятся этот JAR, [run.sh](run.sh), Java 25 и внешний файл настроек.

На macOS можно выбрать JDK 25 для текущего терминала следующими командами.

```bash
export JAVA_HOME="$(/usr/libexec/java_home -v 25)"
export PATH="$JAVA_HOME/bin:$PATH"
java -version
```

Скрипт запускает `java` из PATH. Проверьте PATH самого MCP-клиента, если он
запускается отдельно от терминала.

## Подключение к БД

### 1. Создайте локальный файл настроек

В корне проекта скопируйте [stands-example.properties](stands-example.properties)
в `stands.properties` рядом с [run.sh](run.sh).

```bash
cp -n stands-example.properties stands.properties
```

Флаг `-n` сохраняет существующий файл. Если вы уже настраивали подключение,
перенесите из шаблона только недостающие параметры. Редактируйте
`stands.properties` — этот файл исключён из Git.

### 2. Выберите профиль

При переходе с Quarkus сохраните прежний файл для отката. Для каждой группы
ключей замените префикс `%local.`, `%dev.` или `%ift.` одной строкой
`spring.config.activate.on-profile=<имя>` в начале секции. Между секциями
оставляйте отдельную строку `#---` без соседних комментариев, как в шаблоне.
Замените старые параметры `-Dquarkus.*` в клиенте по примеру ниже.
Указывайте ровно один профиль. При отсутствии секции или URL запуск завершится
с ошибкой.

В шаблоне есть три профиля. Настройте только тот, с которым будете работать.

| Окружение | Параметр запуска | Переменная с паролем |
| --- | --- | --- |
| Локальная база | `-Dspring.profiles.active=local` | `MCP_DB_PASSWORD` |
| Разработка | `-Dspring.profiles.active=dev` | `MCP_DEV_DB_PASSWORD` |
| Интеграционное тестирование | `-Dspring.profiles.active=ift` | `MCP_IFT_DB_PASSWORD` |

В примерах запуска ниже выбран профиль `local`. Его настройки в шаблоне
рассчитаны на базу `demo` и пользователя `mcp_reader`.

```properties
spring.config.activate.on-profile=local
jdbc.url=jdbc:postgresql://localhost:5432/demo
jdbc.user=mcp_reader
jdbc.password=${MCP_DB_PASSWORD}
jdbc.max_long_data=100
```

Замените адрес, порт, имя базы и пользователя на свои. Если PostgreSQL работает
в Docker, а сервер запускается на хосте, укажите опубликованный порт контейнера.
Храните параметры внутри секции выбранного профиля. Необязательный `jdbc.max_long_data`
по умолчанию ограничивает каждое значение в результатах SQL первыми 100 символами.

### 3. Передайте пароль

Оставьте в файле выражение `${MCP_DB_PASSWORD}`. Для ручного запуска с профилем
`local` выполните в Bash следующие команды и введите пароль при запросе.

```bash
read -r -s -p "Пароль PostgreSQL: " MCP_DB_PASSWORD
echo
export MCP_DB_PASSWORD
```

Запустите сервер в том же терминале. Если сервер запускает MCP-клиент,
задайте переменную в окружении клиента. Для `dev` и `ift` замените имя переменной
и параметр запуска на соответствующие значения из таблицы.

**Права доступа.** Сервер передаёт SQL в PostgreSQL без проверки на чтение.
Для просмотра данных используйте отдельную роль с правом чтения нужных таблиц.
Все семь инструментов принимают необязательные `url`, `user` и `password`.
Каждый переданный аргумент заменяет соответствующую настройку профиля на один
вызов. Храните пароль вне запросов и истории чата.

## Запуск

### Из MCP-клиента

Если клиент поддерживает конфигурацию `mcpServers`, добавьте запись
`mcp-postgres` в его настройки. Замените `/path/to/mcp-postgres` абсолютным
путём к проекту. Клиенту должны быть доступны `bash`, `java` и переменная
окружения с паролем.

```json
{
  "mcpServers": {
    "mcp-postgres": {
      "command": "bash",
      "args": [
        "/path/to/mcp-postgres/run.sh",
        "-Dspring.profiles.active=local",
        "-Dspring.config.additional-location=file:./stands.properties",
        "-jar",
        "mcp-postgres-1.0.0-runner.jar"
      ]
    }
  }
}
```

Клиент сам запустит процесс. Скрипт переходит в каталог проекта, поэтому пути
к JAR и `stands.properties` в аргументах остаются относительными. Для первой
проверки попросите клиента выполнить через `jdbc_execute_query` запрос
`SELECT current_database() AS db` и сверьте имя базы.

### Вручную в терминале

Запустите ту же конфигурацию из корня проекта.

```bash
bash run.sh -Dspring.profiles.active=local -Dspring.config.additional-location=file:./stands.properties \
  -jar mcp-postgres-1.0.0-runner.jar
```

Процесс ждёт сообщения в `stdin`. Вставляйте каждое сообщение целиком в одну
строку и нажимайте Enter. Начните с инициализации сессии.

```json
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"local-check","version":"1.0"}}}
```

Дождитесь ответа с `id=1`. Отправьте уведомление о готовности и запросите
список инструментов. На уведомление сервер не отвечает.

```jsonl
{"jsonrpc":"2.0","method":"notifications/initialized"}
{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}
```

В `result.tools` должны появиться семь инструментов. Для проверки подключения
к базе выполните любой пример ниже в той же сессии. Для выхода нажмите Ctrl+D.

## Примеры вызова инструментов

Каждый пример содержит готовую строку JSON-RPC для `stdio`. Если клиент
предоставляет форму вызова, выберите инструмент из `params.name` и передайте
поля из `params.arguments`. В примерах ответов показано содержимое
`result.content[0].text` без внешней оболочки JSON-RPC.

### 1. `jdbc_get_schemas` — список схем

Обязательных аргументов нет. Посмотрите, какие схемы доступны в текущей базе.

```json
{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"jdbc_get_schemas","arguments":{}}}
```

```json
["information_schema", "pg_catalog", "public"]
```

### 2. `jdbc_get_tables` — таблицы в схеме

Передайте `schema` для поиска в конкретной схеме. С пустым объектом `{}`
сервер вернёт таблицы из всех схем. Здесь и далее для примера взята база
с таблицами Liquibase. В своей базе используйте имена из результата этого вызова.

```json
{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"jdbc_get_tables","arguments":{"schema":"public"}}}
```

В каждой записи указаны база данных, схема и имя таблицы. Ниже показаны две записи.

```json
[
  {"TABLE_CAT":"demo","TABLE_SCHEM":"public","TABLE_NAME":"databasechangelog"},
  {"TABLE_CAT":"demo","TABLE_SCHEM":"public","TABLE_NAME":"databasechangeloglock"}
]
```

### 3. `jdbc_filter_table_names` — поиск по части имени

Обязательный аргумент `q` задаёт подстроку с учётом регистра. Аргумент
`schema` необязателен. Поиск по `changeloglock` сужает предыдущий список до одной таблицы.

```json
{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"jdbc_filter_table_names","arguments":{"schema":"public","q":"changeloglock"}}}
```

```json
[{"TABLE_CAT":"demo","TABLE_SCHEM":"public","TABLE_NAME":"databasechangeloglock"}]
```

### 4. `jdbc_describe_table` — столбцы и ключи

Укажите имя таблицы в `table`. Передавайте необязательный аргумент `schema`,
если таблицы с таким именем есть в нескольких схемах. Без него сервер выберет
первое совпадение. Если таблица не найдена, результатом будет `{}`.

```json
{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"jdbc_describe_table","arguments":{"schema":"public","table":"databasechangeloglock"}}}
```

В этом фрагменте ответа показан только первый столбец. Он входит в первичный ключ.

```json
{
  "TABLE_CAT": "demo",
  "TABLE_SCHEM": "public",
  "TABLE_NAME": "databasechangeloglock",
  "columns": [
    {"name":"id","type":"int4","column_size":10,"num_prec_radix":10,"default":null,"primary_key":true}
  ],
  "primary_keys": ["id"],
  "foreign_keys": []
}
```

### 5. `jdbc_execute_query` — SQL с результатом в JSON

Во всех трёх SQL-инструментах обязателен аргумент `query`. Следующие примеры
работают даже в пустой базе. Здесь запрос создаёт три строки, а `max_rows`
ограничивает ответ двумя. По умолчанию сервер возвращает до 100 строк.

```json
{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"jdbc_execute_query","arguments":{"query":"SELECT n, n * n AS square FROM generate_series(1, 3) AS n ORDER BY n","max_rows":2}}}
```

```json
[{"n":"1","square":"1"},{"n":"2","square":"4"}]
```

В JSON все значения SQL, кроме `NULL`, передаются как строки. SQL `NULL`
становится JSON-значением `null`. Для пустой выборки сервер возвращает `[]`.

### 6. `jdbc_execute_query_md` — SQL с результатом в Markdown

Аргумент `max_rows` работает так же, как в `jdbc_execute_query`. Для `NULL`
сервер оставляет ячейку пустой.

```json
{"jsonrpc":"2.0","id":8,"method":"tools/call","params":{"name":"jdbc_execute_query_md","arguments":{"query":"SELECT * FROM (VALUES (1, 'Готово'), (2, NULL)) AS t(id, status) ORDER BY id","max_rows":2}}}
```

```markdown
| id | status |
| --- | --- |
| 1 | Готово |
| 2 |  |
```

### 7. `jdbc_query_database` — все строки результата в JSON

Инструмент не принимает `max_rows`. Он собирает весь результат в памяти,
поэтому для больших выборок добавляйте `LIMIT` в SQL. Ограничение длины
значения `jdbc.max_long_data` по-прежнему действует.

```json
{"jsonrpc":"2.0","id":9,"method":"tools/call","params":{"name":"jdbc_query_database","arguments":{"query":"SELECT current_database() AS db, current_schema() AS active_schema"}}}
```

```json
[{"db":"demo","active_schema":"public"}]
```

## Диагностика

| Симптом | Что проверить |
| --- | --- |
| Процесс завершился при запуске | Проверьте `java -version`, имя JAR, расположение `stands.properties` и наличие секции активного профиля. |
| Сервер запустился и ждёт ввода | Для ручного запуска отправьте `initialize`. При работе через клиент проверьте, что выбран транспорт `stdio`. |
| `tools/list` работает, но запрос к БД завершается ошибкой | Соединение открывается при вызове инструмента. Проверьте хост, порт, имя базы, права роли и доступность переменной с паролем. |
| В ответе пришло `result.isError: true` | Прочитайте `result.content[0].text`, исправьте запрос и повторите вызов с новым `id` в той же сессии. |
| Текст в ячейках обрезан | Увеличьте `jdbc.max_long_data` для активного профиля и перезапустите процесс. |

Spring Boot работает без баннера и HTTP-порта. В stdout идут только сообщения JSON-RPC.
Логи текущего запуска записываются в `jdbc-server.log` в корне проекта.
При каждом старте [run.sh](run.sh) удаляет предыдущий лог.

## Проверки

`./gradlew test` запускает JVM-тесты без подключения к БД. Для проверки всех семи
инструментов запустите `./gradlew postgresTest` с настроенным профилем `local`,
доступной таблицей и стандартным ограничением длины ячейки 100. Клиент выполняет
только запросы на чтение. Без файла настроек проверка завершится с ошибкой.

Путь к файлу можно задать через `MCP_CONFIG` (по умолчанию `stands.properties`),
тайм-аут ответа в секундах через `MCP_TIMEOUT` (по умолчанию 15). Для проверки
конкретного JAR укажите `MCP_JAR` и `MCP_JAVA_HOME`. Для сравнения с исходной
версией укажите также `MCP_LEGACY=true` и путь к файлу старого формата.
