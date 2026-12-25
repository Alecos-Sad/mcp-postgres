# Как получить все bundleId и установить published = false

На стенде `local` в таблице `public.application` была одна запись. Через собранный MCP-сервер мы прочитали её, изменили флаг и проверили новое значение отдельным запросом. Дата проверки — 25 декабря 2026 года.

| bundleId | platform | До | После | Изменено строк |
| --- | --- | --- | --- | ---: |
| `by.sadovnick.com` | `IOS` | `true` | `false` | 1 |

**Итог** — один уникальный `bundleId`, одна запись в таблице, ноль записей с `published`, отличным от `false`. Изменили только столбец `published`. Проверка подтверждает состояние PostgreSQL. Она не проверяет, как другие приложения используют этот флаг.

[Запуск](#start) · [Запросы](#requests) · [Методы Java](#methods) · [Ответ](#response) · [Журнал](#logs) · [Ошибки](#errors) · [DatabaseMetaData](#database-metadata) · [ResultSetMetaData](#resultset-metadata)

## Кто управляет операцией

Клиент выбирает инструмент и передаёт готовую строку SQL в `params.arguments.query`. Сервер не интерпретирует текст «поменяй на false» и не содержит отдельного метода `publish`. Логику выбора записей задаёт SQL. Флаг изменяет PostgreSQL, а Java-код открывает соединение, выполняет команду и возвращает результат клиенту.

В одной MCP-сессии мы выполнили пять вызовов инструментов. Каждый из них открыл своё JDBC-соединение.

| JSON-RPC `id` | В журнале | Инструмент | Зачем вызвали | Что получили |
| ---: | ---: | --- | --- | --- |
| 3 | `call=1` | `jdbc_describe_table` | Уточнить структуру таблицы | Столбцы, первичный и внешние ключи |
| 4 | `call=2` | `jdbc_query_database` | Прочитать все приложения | Одна строка с `"published":"true"` |
| 5 | `call=3` | `jdbc_query_database` | Снять флаг публикации | Одна изменённая строка с `"published":"false"` |
| 6 | `call=4` | `jdbc_query_database` | Снова прочитать таблицу | Сохранённое значение `"false"` |
| 7 | `call=5` | `jdbc_query_database` | Проверить полноту результата | `total=1`, `bundles=1`, `remaining=0` |

<a id="start"></a>

## 1. Запуск и регистрация инструментов

1. [run.sh](run.sh) переходит в каталог скрипта, удаляет предыдущий `jdbc-server.log` и запускает `java` из `PATH` с аргументами клиента.
2. [McpPostgresApplication.main()](src/main/java/by/sadovnick/McpPostgresApplication.java#L8) вызывает `SpringApplication.run(...)`. Spring Boot создаёт контекст и находит компоненты пакета `by.sadovnick`. [application.properties](src/main/resources/application.properties) включает синхронный MCP через stdio, выключает баннер и веб-сервер.
3. [JdbcConfiguration](src/main/java/by/sadovnick/JdbcConfiguration.java#L12) проверяет, что активен ровно один профиль и что `jdbc.url` задан в секции этого профиля. [JdbcProperties](src/main/java/by/sadovnick/JdbcProperties.java#L7) хранит параметры подключения и лимит длины ячейки. На этом этапе JDBC-соединение ещё не открыто.
4. Spring передаёт `ConnectionFactory`, `MetadataService` и `QueryService` в конструктор [PostgresTools](src/main/java/by/sadovnick/PostgresTools.java). Spring AI регистрирует пять методов с `@McpTool`. Ещё две схемы создаёт `limitedQueries()` через `limitedQuery(...)`, чтобы сохранить имя аргумента `max_rows`. Для нашего сценария нужны два аннотированных метода — `describeTable()` и `queryDatabase()`.

Для воспроизведения нужна Java 25. В ходе проверки использовалась временная копия настроек `local` в формате Spring. Исходный пользовательский `stands.properties` остался в формате Quarkus. Команда ниже рассчитана на файл по образцу [stands-example.properties](stands-example.properties) с секцией `spring.config.activate.on-profile=local` и ключами `jdbc.*` без префикса `%local.`. Пароль передаётся через окружение.

```bash
bash run.sh -Dspring.profiles.active=local \
    -Dspring.config.additional-location=file:./stands.properties \
    -Dlogging.level.by.sadovnick=DEBUG \
    -jar mcp-postgres-1.0.0-runner.jar
```

Клиент отправляет по одной строке JSON в stdin. Сначала отправляем только `initialize` и ждём ответа с `id=1`.

```json
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"local-check","version":"1"}}}
```

После согласования версии отправляем уведомление и запрашиваем каталог. На уведомление ответа нет. В ответе с `id=2` проверяем наличие семи инструментов.

```jsonl
{"jsonrpc":"2.0","method":"notifications/initialized"}
{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}
```

<a id="requests"></a>

## 2. Как нашли таблицу и выбрали записи

Поиск `jdbc_filter_table_names` с `q="bundle"` вернул `[]`. Метод [MetadataService.listTables()](src/main/java/by/sadovnick/MetadataService.java#L49) проверяет подстроку в **имени таблицы**. Для поиска по столбцам при предварительном обследовании запросили `information_schema.columns`. Такой запрос можно передать в `jdbc_query_database`.

```sql
SELECT table_schema, table_name, column_name, data_type, is_nullable
FROM information_schema.columns
WHERE lower(replace(column_name, '_', '')) IN ('bundleid', 'published')
ORDER BY table_schema, table_name, ordinal_position;
```

В локальной БД `bundle_id` есть в `public.application`, `public.instance_id_info` и `public.instance_id_idp_info`. Оба нужных столбца есть только в `public.application`. В двух остальных таблицах не нашлось дополнительных уникальных `bundle_id`. Их данные не менялись.

### Вызов 1. Уточняем типы и ключи

```json
{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"jdbc_describe_table","arguments":{"schema":"public","table":"application"}}}
```

[PostgresTools.describeTable()](src/main/java/by/sadovnick/PostgresTools.java#L70) передаёт в общий метод `execute()` действие для текущего соединения. Внутри него `connection.getMetaData()` даёт объект JDBC `DatabaseMetaData`. Дальше [MetadataService.tableDetails()](src/main/java/by/sadovnick/MetadataService.java#L62) собирает описание.

- `findTables()` вызывает `getTables(...)`. Если подходящей таблицы нет, метод возвращает `{}`. В таком случае останавливаемся и проверяем профиль, схему и имя.
- `tableIdentity()` извлекает каталог, схему и имя таблицы. `readNames(getPrimaryKeys(...), "COLUMN_NAME")` возвращает первичный ключ `id` типа UUID.
- `columns()` читает результаты `getColumns(...)`. Здесь видны `bundle_id` типа `varchar`, `platform` типа `varchar`, `published` типа `bool` и `deleted_at` типа `timestamp`.
- `foreignKeys()` группирует данные `getImportedKeys(...)` по имени связи. Затем Jackson превращает собранное описание в JSON.

Уникальный индекс по паре `(bundle_id, platform)` проверили отдельно через системный каталог `pg_index`. Метод `tableDetails()` не перечисляет уникальные индексы. Один идентификатор может встречаться на нескольких платформах, поэтому для записи используем оба поля.

Подробный разбор [шести SQL-запросов внутри четырёх методов DatabaseMetaData](#database-metadata) приведён в разделе 7.1.

### Вызов 2. Получаем все приложения до изменения

```sql
SELECT bundle_id AS "bundleId", platform, published
FROM public.application
ORDER BY bundle_id, platform;
```

```json
{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"jdbc_query_database","arguments":{"query":"SELECT bundle_id AS \"bundleId\", platform, published FROM public.application ORDER BY bundle_id, platform"}}}
```

В `result.content[0].text` получили следующий JSON.

```json
[{"bundleId":"by.sadovnick.com","platform":"IOS","published":"true"}]
```

Кавычки в `AS "bundleId"` сохраняют регистр ключа. Если клиенту нужен только список уникальных идентификаторов, достаточно `SELECT DISTINCT bundle_id AS "bundleId" FROM public.application ORDER BY 1`. Для изменения сохраняем платформу и текущее состояние. Дополнительно проверили, что у найденной записи `deleted_at IS NULL`.

### Вызов 3. Меняем флаг и возвращаем изменённую запись

**Этот запрос выполняет запись.** При проверке он уже был выполнен один раз. Чтобы посмотреть текущее состояние, достаточно вызовов 4 и 5.

```sql
UPDATE public.application
SET published = FALSE
WHERE bundle_id = 'by.sadovnick.com'
  AND platform = 'IOS'
  AND deleted_at IS NULL
  AND published IS DISTINCT FROM FALSE
RETURNING bundle_id AS "bundleId", platform, published;
```

- `SET` задаёт логическое значение PostgreSQL. В таблице хранится `boolean`.
- Пара `bundle_id` и `platform` ограничивает обновление одной проверенной записью. Строки, добавленные позднее с другими ключами, под это условие не попадут.
- `deleted_at IS NULL` исключает помеченные на удаление записи. `IS DISTINCT FROM FALSE` исключает повторную запись того же значения. При неизменном состоянии повторный запуск вернёт `[]`.
- `RETURNING` возвращает новые значения только для затронутых строк. Это даёт JDBC тот же интерфейс чтения строк, что и у `SELECT`. [PostgreSQL UPDATE](https://www.postgresql.org/docs/current/sql-update.html)

Точная команда клиента в одну строку для stdio приведена отдельно от команд чтения.

```json
{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"jdbc_query_database","arguments":{"query":"UPDATE public.application SET published = FALSE WHERE bundle_id = 'by.sadovnick.com' AND platform = 'IOS' AND deleted_at IS NULL AND published IS DISTINCT FROM FALSE RETURNING bundle_id AS \"bundleId\", platform, published"}}}
```

В этом запуске одна пара ключей покрывала всю таблицу. Если в другом окружении приложений несколько, данный запрос по-прежнему затронет только указанную пару. Для заранее согласованного набора пар можно использовать условие `(bundle_id, platform) IN (...)` и сохранить обе проверки состояния. Не следует подставлять в SQL обрезанные или непроверенные значения из ответа клиента.

<a id="methods"></a>

## 3. Что происходит внутри сервиса при UPDATE

Запросы 2–5 проходят один и тот же путь. На схеме показан вызов с JSON-RPC `id=5`. Подпись `call=3` относится к внутреннему журналу процесса.

```text
MCP client  -- tools/call, id=5 -->  Spring AI MCP (stdio)
                                       |
                                       v
PostgresTools.queryDatabase(query, user, password, url)
  +-- execute("query database", ..., operation)
       +-- ConnectionFactory.withConnection(..., operation)
       |    +-- opener.open(...) --> DriverManager.getConnection(...)
       |    +-- operation.execute(connection)
       |    |    +-- QueryService.runQuery(connection, query, 2147483647, JSON)
       |    |         +-- connection.createStatement()
       |    |         +-- statement.executeQuery(sql) --> PostgreSQL
       |    |         |                              <-- ResultSet
       |    |         +-- ResultFormatter.formatJson(rows, maxRows)
       |    |         |    +-- columnNames(rows.getMetaData())
       |    |         |    +-- rows.next() --> cellValue(rows, i)
       |    |         |    +-- mapper.writeValueAsString(result)
       |    |         +-- close ResultSet, Statement
       |    +-- close Connection
       +-- CallToolResult.builder().addTextContent(text).isError(false).build()
                                       |
MCP client  <-- JSON-RPC, id=5  -------+
```

### 3.1. Как SQL попадает в JDBC

1. **Выбор метода.** Spring AI сопоставляет `params.name` со значением `@McpTool(name = "jdbc_query_database")`. В [PostgresTools.queryDatabase()](src/main/java/by/sadovnick/PostgresTools.java#L82) попадают строка `query` и три необязательных параметра подключения. В нашем запросе они отсутствуют.
2. **Подготовка действия.** `queryDatabase()` создаёт лямбда-выражение `connection -> queries.runQuery(connection, query, Integer.MAX_VALUE, QueryService.Format.JSON)`. На этом шаге SQL ещё не выполнен. Лямбда хранит запрос и ждёт открытое соединение.
3. **Начало вызова.** [PostgresTools.execute()](src/main/java/by/sadovnick/PostgresTools.java#L128) получает следующий номер из `AtomicLong`, записывает его в контекст логирования MDC, запускает таймер и вызывает `connections.withConnection(..., operation)`.
4. **Подключение.** [ConnectionFactory.withConnection()](src/main/java/by/sadovnick/ConnectionFactory.java#L38) выбирает `url`, `user` и `password` по отдельности. Для каждого отсутствующего аргумента берётся значение из `JdbcProperties`. В рабочем приложении `opener.open(...)` вызывает `DriverManager.getConnection(...)`. Настройки профиля при этом не меняются.
5. **Выполнение лямбды.** Вызов `operation.execute(connection)` передаёт полученное соединение в [QueryService.runQuery()](src/main/java/by/sadovnick/QueryService.java#L24). Здесь `connection.createStatement()` создаёт JDBC-команду, а `statement.executeQuery(sql)` отправляет SQL в PostgreSQL. Сервер БД проверяет `WHERE`, меняет `published` и формирует набор строк из `RETURNING`.
6. **Выбор формата.** Ветка `case JSON` передаёт `ResultSet` и `maxRows` в `formatJson()`. Для `jdbc_execute_query_md` здесь вызывался бы `formatMarkdown()`. В выбранном инструменте этот путь не используется.

**Почему выбран `jdbc_query_database`.** Он передаёт `Integer.MAX_VALUE` и не ограничивает ответ первыми 100 строками. У `jdbc_execute_query` и `jdbc_execute_query_md` лимит по умолчанию равен 100. Форматтер применяет его при обходе результата, когда SQL уже передан БД. **`max_rows=1` не ограничивает количество изменяемых записей.** Область действия `UPDATE` задаёт `WHERE`. При большой таблице учитывайте, что JSON-массив собирается в памяти целиком.

### 3.2. Как строка PostgreSQL превращается в JSON

[ResultFormatter.formatJson()](src/main/java/by/sadovnick/ResultFormatter.java#L43) обрабатывает результат по шагам.

| Шаг | Метод | Значение в данном вызове |
| --- | --- | --- |
| Определить ключи | `columnNames(rows.getMetaData())` вызывает `getColumnCount()` и `getColumnName(i)` | `bundleId`, `platform`, `published` |
| Перейти к первой записи | `rows.next()` | `true`, строка доступна |
| Прочитать три ячейки | `cellValue(rows, i)` вызывает `rows.getObject(i)` для индексов 1, 2, 3 | Две строки и логическое значение `false` |
| Подготовить поля | `value.toString()` и проверка длины | `"by.sadovnick.com"`, `"IOS"`, `"false"` |
| Собрать строку | `LinkedHashMap.put(...)`, затем `result.add(row)` | Один объект в списке |
| Завершить обход | Следующий `rows.next()` | `false`, больше строк нет |
| Сериализовать список | `JsonMapper.writeValueAsString(result)` | Строка с JSON-массивом |

SQL `NULL` остаётся JSON-значением `null`. Остальные значения передаются строками. `jdbc.max_long_data` ограничивает каждую ячейку, по умолчанию до 100 символов. Проверенный `bundleId` имеет длину 16, поэтому в ответ попал целиком.

В [разделе 7.2](#resultset-metadata) на той же выборке показано, как `ResultSetMetaData` получает псевдонимы полей и при каких условиях запрашивает дополнительные сведения у PostgreSQL.

<a id="response"></a>

## 4. Возврат результата и проверка записи

При выходе из `runQuery()` конструкция try-with-resources закрывает `ResultSet`, затем `Statement`. Когда `operation.execute(...)` возвращает текст, `withConnection()` закрывает `Connection`. Затем `PostgresTools.execute()` записывает длительность в журнал и формирует `CallToolResult`. Spring AI помещает результат в ответ с исходным идентификатором и отправляет его в stdout.

Фактическое содержимое ответа на запись с добавленными отступами для чтения выглядит так.

```json
{
    "jsonrpc": "2.0",
    "id": 5,
    "result": {
        "content": [
            {
                "type": "text",
                "text": "[{\"bundleId\":\"by.sadovnick.com\",\"platform\":\"IOS\",\"published\":\"false\"}]"
            }
        ],
        "isError": false
    }
}
```

Внешний `isError` — логический признак успеха вызова. Внутренний `published` — строковое представление столбца. Клиент сначала проверяет ошибку JSON-RPC и `result.isError`, затем разбирает текстовый блок. Например, для уже разобранного ответа `response` на JavaScript можно написать следующий код.

```javascript
if (response.error || response.result.isError) {
    throw new Error("Не удалось подтвердить изменение");
}
const rows = JSON.parse(response.result.content[0].text);
const changedBundleIds = rows
    .filter(row => row.published === "false")
    .map(row => row.bundleId);
```

Здесь `changedBundleIds` равен `["by.sadovnick.com"]`. Нельзя использовать `Boolean(row.published)` для проверки флага — строка `"false"` непустая и в JavaScript преобразуется в `true`.

### Вызов 4. Проверяем значение через новое соединение

```json
{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"jdbc_query_database","arguments":{"query":"SELECT bundle_id AS \"bundleId\", platform, published FROM public.application ORDER BY bundle_id, platform"}}}
```

```json
[{"bundleId":"by.sadovnick.com","platform":"IOS","published":"false"}]
```

У нового JDBC-соединения по умолчанию включён auto-commit. В этом сервисе код не вызывает `setAutoCommit(false)`. Повторное чтение через другое соединение показало, что изменение сохранилось. У вызовов нет общей транзакции, поэтому отправлять `BEGIN`, `UPDATE` и `COMMIT` тремя отдельными вызовами MCP нельзя. [JDBC Connection](https://docs.oracle.com/en/java/javase/25/docs/api/java.sql/java/sql/Connection.html)

### Вызов 5. Проверяем итог для всей таблицы

```json
{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"jdbc_query_database","arguments":{"query":"SELECT count(*) AS total, count(DISTINCT bundle_id) AS bundles, count(*) FILTER (WHERE published IS DISTINCT FROM FALSE) AS remaining FROM public.application"}}}
```

```json
[{"total":"1","bundles":"1","remaining":"0"}]
```

`total` считает записи, `bundles` — уникальные идентификаторы, `remaining` — строки, где цель ещё не достигнута. Проверка охватывает всю таблицу, включая логически удалённые строки. Для данного запуска важны оба условия — ожидаемая запись существует и `remaining = 0`. Одного нулевого остатка недостаточно, поскольку он возможен и в пустой таблице.

<a id="logs"></a>

## 5. Как читать журнал вызова

[logback-spring.xml](src/main/resources/logback-spring.xml) направляет журнал в `jdbc-server.log`. На уровне INFO видны начало и успешное завершение операции с длительностью. Параметр `-Dlogging.level.by.sadovnick=DEBUG` добавляет открытие JDBC-соединения, формат, лимит и количество сформированных строк. Следующий запуск через `run.sh` удалит старый журнал.

Фрагмент журнала реальной записи и последующего чтения из этого запуска сохранён ниже.

```text
2026-12-25 13:56:40,020 INFO  by.sadovnick.PostgresTools [call=3] - Started query database
2026-12-25 13:56:40,028 DEBUG by.sadovnick.ConnectionFactory [call=3] - JDBC connection opened
2026-12-25 13:56:40,028 DEBUG by.sadovnick.QueryService [call=3] - Executing statement format=JSON maxRows=2147483647
2026-12-25 13:56:40,036 DEBUG by.sadovnick.ResultFormatter [call=3] - Formatted JSON rows=1
2026-12-25 13:56:40,036 INFO  by.sadovnick.PostgresTools [call=3] - Completed query database in 15 ms
2026-12-25 13:56:40,036 INFO  by.sadovnick.PostgresTools [call=4] - Started query database
2026-12-25 13:56:40,041 DEBUG by.sadovnick.ConnectionFactory [call=4] - JDBC connection opened
2026-12-25 13:56:40,041 DEBUG by.sadovnick.QueryService [call=4] - Executing statement format=JSON maxRows=2147483647
2026-12-25 13:56:40,043 DEBUG by.sadovnick.ResultFormatter [call=4] - Formatted JSON rows=1
2026-12-25 13:56:40,043 INFO  by.sadovnick.PostgresTools [call=4] - Completed query database in 6 ms
```

Номер `call` назначает сервер внутри `execute()`. Его последовательность начинается заново при старте процесса. JSON-RPC `id` задаёт клиент, поэтому для одной операции номера могут отличаться. В этом примере `id=5` соответствует `call=3`, поскольку инициализация и запрос каталога не вызывают `execute()`.

`rows=1` показывает размер сформированного результата. У запроса с `RETURNING` это одна возвращённая изменённая запись. У агрегатного `SELECT count(*)` это одна строка со счётчиками независимо от размера таблицы. Значения полей, SQL и учётные данные в добавленные сообщения не выводятся.

<a id="errors"></a>

## 6. Если результат отличается от ожидаемого

| Наблюдение | Что проверить |
| --- | --- |
| `isError=false`, но `RETURNING` вернул `[]` | Прочитать строку по паре ключей. Флаг мог уже быть `false`, запись могла отсутствовать или иметь заполненный `deleted_at`. |
| `isError=true` и указан `SQLSTATE` | `execute()` перехватил `SQLException` и вызвал `error()`. Проверить права роли, таблицу и синтаксис. Например, `42501` означает недостаточные права. |
| Выполнили `UPDATE` без `RETURNING` и получили ошибку | `Statement.executeQuery()` ожидает набор строк. Перед повторной записью перечитать состояние, поскольку ошибка получения результата сама по себе не доказывает откат. [JDBC Statement](https://docs.oracle.com/en/java/javase/25/docs/api/java.sql/java/sql/Statement.html#executeQuery(java.lang.String)) |
| Ответ потерян или возникла ошибка сериализации | Сначала выполнить контрольный `SELECT`. `JacksonException` обрабатывается при формировании ответа, когда БД уже могла выполнить команду. |
| `remaining > 0` | Сравнить оставшиеся пары ключей и `deleted_at` с согласованным набором. Между вызовами данные могли измениться. |

Работу клиента с JSON-RPC можно проследить в [McpClient](src/test/java/by/sadovnick/McpClient.java), проверку контракта — в [McpContractTest](src/test/java/by/sadovnick/McpContractTest.java), а проверку журнала и завершения процесса — в [StdioTest](src/test/java/by/sadovnick/StdioTest.java). Автоматические проверки используют операции чтения и не меняют флаг публикации.

<a id="jdbc-metadata"></a>

## 7. Откуда JDBC получает метаданные

У таблицы `public.application` **11 столбцов**, а в ответе на наш запрос **3 поля**. В базе столбец называется `bundle_id`, клиент получает ключ `bundleId`. Оба описания верны. Первое относится к таблице, второе — к конкретной выборке.

| Вопрос | `DatabaseMetaData` | `ResultSetMetaData` |
| --- | --- | --- |
| Что можно узнать в нашем сценарии? | Какие таблицы, столбцы и ключи доступны через соединение | Сколько полей в ответе, в каком порядке и под какими именами |
| Откуда берётся объект? | `connection.getMetaData()` | `rows.getMetaData()` |
| Реализация pgJDBC | `PgDatabaseMetaData` | `PgResultSetMetaData` |
| Кто использует в проекте? | [MetadataService.tableDetails()](src/main/java/by/sadovnick/MetadataService.java#L62) | [ResultFormatter.columnNames()](src/main/java/by/sadovnick/ResultFormatter.java#L25) |
| Сколько дополнительных SQL-команд увидели? | 6 при полном описании `public.application` | 0 при получении имён для JSON |

**Как проверяли.** В отдельном диагностическом процессе вызвали `MetadataService.tableDetails()` и `ResultFormatter.formatJson()` из собранного JAR с pgJDBC **42.7.15** и PostgreSQL **17.11**. Для каждого пути открыли отдельное соединение в режиме чтения. Для проверки результата использовали `SELECT` с теми же тремя полями, что и в `RETURNING`. Повторной записи не было.

В журнале драйвера `org.postgresql.core.v3.QueryExecutorImpl` на уровне `FINEST` сопоставили сообщения `Parse` (SQL), `Bind` (значения параметров) и `Execute` (выполнение). Это три этапа одной команды. Ниже приведён SQL из трассировки с отступами и завершающими точками с запятой для удобства чтения. Число запросов зависит от версии драйвера, сервера, параметров и состояния кэша.

> Журнал из [раздела 5](#logs) показывает вызовы нашего сервиса. Для SQL ниже использовалась отдельная трассировка драйвера. Постоянно включать её на рабочем стенде рискованно — в `Bind` могут оказаться значения пользовательских параметров.

<a id="database-metadata"></a>

### 7.1. DatabaseMetaData — от соединения до описания таблицы

[DatabaseMetaData](https://docs.oracle.com/en/java/javase/25/docs/api/java.sql/java/sql/DatabaseMetaData.html) — интерфейс JDBC. Spring внедряет в `PostgresTools` экземпляр нашего `MetadataService`. Объект JDBC поступает обычным аргументом метода, когда [ConnectionFactory.withConnection()](src/main/java/by/sadovnick/ConnectionFactory.java#L38) уже открыл соединение.

```java
// Фрагмент PostgresTools.describeTable()
return execute("describe table", user, password, url, connection ->
        metadata.tableDetails(connection.getMetaData(), schema, table));
```

В этом фрагменте `metadata` слева от точки — Spring-компонент `MetadataService`. Выражение `connection.getMetaData()` внутри скобок возвращает `DatabaseMetaData`.

1. `PgConnection.getMetaData()` проверяет, открыто ли соединение. При первом обращении он создаёт `new PgDatabaseMetaData(this)`. Конструктор сохраняет ссылку на соединение.
2. При следующем обращении к тому же `PgConnection` драйвер возвращает сохранённый объект. В проверке выражение `connection.getMetaData() == connection.getMetaData()` дало `true`. На этом участке трассировки SQL не было.
3. Запросы к PostgreSQL начинаются при вызове методов поиска. Для нашего сценария [PostgresTools.describeTable()](src/main/java/by/sadovnick/PostgresTools.java#L70) передаёт `schema="public"` и `table="application"`. В `tableDetails()` выполняются четыре операции JDBC.

| Порядок SQL | Метод | Что происходит |
| --- | --- | --- |
| 1 | `getTables(null, "public", "application", new String[]{"TABLE"})` | Находит таблицу и возвращает её каталог, схему и имя |
| 2, 3 | `getPrimaryKeys(catalog, "public", "application")` | Сначала узнаёт текущий каталог соединения, затем получает ключ `id` |
| 4 | `getColumns(catalog, "public", "application", null)` | Возвращает описание всех 11 столбцов |
| 5, 6 | `getImportedKeys(catalog, "public", "application")` | Читает предел числа полей индекса, затем ищет внешние ключи этой таблицы |

В основных запросах 1, 3, 4 и 6 драйвер передал одни и те же параметры. Ниже фрагмент реального `Bind`.

```text
FE=> Bind(stmt=null,portal=null,$1=<('public')>,type=VARCHAR,$2=<('application')>,type=VARCHAR)
```

`$1` и `$2` — позиции параметров в протоколе PostgreSQL. В тексте подготовленного JDBC-запроса до отправки стоят `?`. Для разового воспроизведения в SQL-редакторе замените `$1` на `'public'::varchar`, а `$2` на `'application'::varchar`. Имена в запросах ниже отображены так, как их формирует драйвер.

#### SQL 1. Поиск таблицы через getTables()

[findTables()](src/main/java/by/sadovnick/MetadataService.java#L37) передаёт в драйвер имя схемы, шаблон имени таблицы и массив допустимых типов. `pg_namespace` содержит схемы, `pg_class` — объекты базы, включая таблицы. Условие `c.relkind = 'r'` в этом запросе оставляет обычные таблицы. Большой `CASE` формирует стандартное JDBC-поле `TABLE_TYPE`.

<details>
<summary>Полный SQL из трассировки getTables()</summary>

```sql
SELECT current_database() AS "TABLE_CAT",
       n.nspname AS "TABLE_SCHEM",
       c.relname AS "TABLE_NAME",
       CASE n.nspname OPERATOR(pg_catalog.~) '^pg_' OR n.nspname = 'information_schema'
           WHEN true THEN CASE
               WHEN n.nspname = 'pg_catalog' OR n.nspname = 'information_schema' THEN CASE c.relkind
                   WHEN 'r' THEN 'SYSTEM TABLE'
                   WHEN 'v' THEN 'SYSTEM VIEW'
                   WHEN 'i' THEN 'SYSTEM INDEX'
                   ELSE NULL END
               WHEN n.nspname = 'pg_toast' THEN CASE c.relkind
                   WHEN 'r' THEN 'SYSTEM TOAST TABLE'
                   WHEN 'i' THEN 'SYSTEM TOAST INDEX'
                   ELSE NULL END
               ELSE CASE c.relkind
                   WHEN 'r' THEN 'TEMPORARY TABLE'
                   WHEN 'p' THEN 'TEMPORARY TABLE'
                   WHEN 'i' THEN 'TEMPORARY INDEX'
                   WHEN 'S' THEN 'TEMPORARY SEQUENCE'
                   WHEN 'v' THEN 'TEMPORARY VIEW'
                   ELSE NULL END
               END
           WHEN false THEN CASE c.relkind
               WHEN 'r' THEN 'TABLE'
               WHEN 'p' THEN 'PARTITIONED TABLE'
               WHEN 'i' THEN 'INDEX'
               WHEN 'P' then 'PARTITIONED INDEX'
               WHEN 'S' THEN 'SEQUENCE'
               WHEN 'v' THEN 'VIEW'
               WHEN 'c' THEN 'TYPE'
               WHEN 'f' THEN 'FOREIGN TABLE'
               WHEN 'm' THEN 'MATERIALIZED VIEW'
               ELSE NULL END
           ELSE NULL
       END AS "TABLE_TYPE",
       d.description AS "REMARKS",
       '' as "TYPE_CAT", '' as "TYPE_SCHEM", '' as "TYPE_NAME",
       '' AS "SELF_REFERENCING_COL_NAME", '' AS "REF_GENERATION"
FROM pg_catalog.pg_namespace n, pg_catalog.pg_class c
LEFT JOIN pg_catalog.pg_description d
    ON (c.oid = d.objoid AND d.objsubid = 0
        and d.classoid OPERATOR(pg_catalog.=) 'pg_class'::regclass)
WHERE c.relnamespace = n.oid
  AND n.nspname OPERATOR(pg_catalog.~~) $1
  AND c.relname OPERATOR(pg_catalog.~~) $2
  AND (false OR (c.relkind = 'r' AND n.nspname OPERATOR(pg_catalog.!~) '^pg_'
                 AND n.nspname <> 'information_schema'))
ORDER BY "TABLE_TYPE", "TABLE_SCHEM", "TABLE_NAME";
```

</details>

`OPERATOR(pg_catalog.~~)` соответствует `LIKE`. Шаблоны допускают `%` и `_`. Для `application` совпадение однозначно. При поиске имени с подчёркиванием стоит сверить `TABLE_NAME` в ответе, поскольку [tableDetails()](src/main/java/by/sadovnick/MetadataService.java#L64) использует первое совпадение. Если `rows.next()` возвращает `false`, сервис сразу отдаёт `{}`, и запросов 2–6 нет.

#### SQL 2 и 3. Текущий каталог и первичный ключ

`PgDatabaseMetaData.getPrimaryKeys()` вызывает `connection.getCatalog()`. В данном новом соединении имя каталога ещё не было сохранено. Драйвер отправил короткий запрос и запомнил его результат в `PgConnection`.

```sql
select current_catalog;
```

Затем он запросил столбцы первичного ключа. Условие `con.contype = 'p'` выбирает первичный ключ. `con.conkey` содержит номера его столбцов, `pg_attribute` позволяет получить их имена, а `KEY_SEQ` задаёт порядок частей ключа.

```sql
SELECT result.TABLE_CAT AS "TABLE_CAT",
       result.TABLE_SCHEM AS "TABLE_SCHEM",
       result.TABLE_NAME AS "TABLE_NAME",
       result.COLUMN_NAME AS "COLUMN_NAME",
       result.KEY_SEQ AS "KEY_SEQ",
       result.PK_NAME AS "PK_NAME"
FROM (
    SELECT current_database() AS TABLE_CAT, n.nspname AS TABLE_SCHEM,
           ct.relname AS TABLE_NAME, a.attname AS COLUMN_NAME,
           (information_schema._pg_expandarray(con.conkey)).n AS KEY_SEQ,
           con.conname AS PK_NAME,
           information_schema._pg_expandarray(con.conkey) AS KEYS,
           a.attnum AS A_ATTNUM
    FROM pg_catalog.pg_constraint con
    JOIN pg_catalog.pg_class ct ON (con.conrelid = ct.oid)
    JOIN pg_catalog.pg_namespace n ON (ct.relnamespace = n.oid)
    JOIN pg_catalog.pg_attribute a ON (a.attrelid = ct.oid)
    WHERE con.contype = 'p'
      AND n.nspname OPERATOR(pg_catalog.=) $1
      AND ct.relname OPERATOR(pg_catalog.=) $2
) result
where result.A_ATTNUM = (result.KEYS).x
ORDER BY result.table_name, result.pk_name, result.key_seq;
```

[readNames()](src/main/java/by/sadovnick/MetadataService.java#L27) считывает поле `COLUMN_NAME` из каждой строки и закрывает этот `ResultSet`. В нашем случае получается `["id"]`. Пара `(bundle_id, platform)` относится к отдельному уникальному индексу, поэтому её здесь нет.

#### SQL 4. Столбцы таблицы через getColumns()

Последний аргумент `null` в `getColumns(catalog, schemaName, name, null)` снимает ограничение по имени столбца. Драйвер читает системные каталоги, даже если в самой таблице приложений нет ни одной записи.

```sql
SELECT * FROM (
    SELECT current_database() AS current_database, n.nspname, c.relname,
           a.attname, a.atttypid,
           a.attnotnull OR (t.typtype = 'd' AND t.typnotnull) AS attnotnull,
           a.atttypmod, a.attlen, t.typtypmod,
           row_number() OVER (PARTITION BY a.attrelid ORDER BY a.attnum) AS attnum,
           nullif(a.attidentity, '') as attidentity,
           nullif(a.attgenerated, '') as attgenerated,
           pg_catalog.pg_get_expr(def.adbin, def.adrelid) AS adsrc,
           dsc.description, t.typbasetype, t.typtype
    FROM pg_catalog.pg_namespace n
    JOIN pg_catalog.pg_class c ON (c.relnamespace = n.oid)
    JOIN pg_catalog.pg_attribute a ON (a.attrelid = c.oid)
    JOIN pg_catalog.pg_type t ON (a.atttypid = t.oid)
    LEFT JOIN pg_catalog.pg_attrdef def ON (a.attrelid = def.adrelid AND a.attnum = def.adnum)
    LEFT JOIN pg_catalog.pg_description dsc ON (c.oid = dsc.objoid AND a.attnum = dsc.objsubid)
    LEFT JOIN pg_catalog.pg_class dc ON (dc.oid = dsc.classoid AND dc.relname = 'pg_class')
    LEFT JOIN pg_catalog.pg_namespace dn ON (dc.relnamespace = dn.oid AND dn.nspname = 'pg_catalog')
    WHERE c.relkind in ('r','p','v','f','m') and a.attnum > 0 AND NOT a.attisdropped
      AND n.nspname OPERATOR(pg_catalog.~~) $1
      AND c.relname OPERATOR(pg_catalog.~~) $2
) c WHERE true
ORDER BY nspname, c.relname, attnum;
```

Почему Java читает `COLUMN_NAME`, хотя в SQL указано `a.attname`? Внутри `PgDatabaseMetaData.getColumns()` драйвер преобразует результаты запроса в стандартный для JDBC набор полей. Затем [MetadataService.columns()](src/main/java/by/sadovnick/MetadataService.java#L80) выбирает нужные поля для ответа MCP.

| Источник | Что получает Java | Что попадает в JSON описания |
| --- | --- | --- |
| `a.attname` | `COLUMN_NAME` | `"name":"published"` |
| `a.atttypid` и сведения о типе | `TYPE_NAME` | `"type":"bool"` |
| Характеристики типа | `COLUMN_SIZE` и `NUM_PREC_RADIX` | Числа `column_size` и `num_prec_radix` |
| Выражение из `pg_attrdef` | `COLUMN_DEF` | `default` или `null` |
| Список ключей из SQL 3 | `primaryKeys.contains(name)` | `"primary_key":false` для `published` |

Описание `"type":"bool"` говорит, какие значения может хранить столбец. Текущее значение флага конкретного приложения мы узнаём только при чтении данных.

#### SQL 5 и 6. Внешние ключи через getImportedKeys()

Внутри `getImportedKeys()` драйвер вызывает `getImportedExportedKeys(...)` с `application` на стороне внешнего ключа. Сначала `getMaxIndexKeys()` узнаёт максимальное число полей индекса на этом сервере и сохраняет значение в объекте метаданных.

```sql
SELECT setting FROM pg_catalog.pg_settings WHERE name='max_index_keys';
```

На локальном сервере получено `32`. Поэтому в следующей команде появляется `generate_series(1, 32)`. Это граница перебора позиций в составном ключе. У таблицы может быть меньше столбцов или вообще не быть внешних ключей.

<details>
<summary>Полный SQL из трассировки getImportedKeys()</summary>

```sql
SELECT current_database() AS "PKTABLE_CAT", pkn.nspname AS "PKTABLE_SCHEM",
       pkc.relname AS "PKTABLE_NAME", pka.attname AS "PKCOLUMN_NAME",
       current_database() AS "FKTABLE_CAT", fkn.nspname AS "FKTABLE_SCHEM",
       fkc.relname AS "FKTABLE_NAME", fka.attname AS "FKCOLUMN_NAME",
       pos.n AS "KEY_SEQ",
       CASE con.confupdtype
           WHEN 'c' THEN 0 WHEN 'n' THEN 2 WHEN 'd' THEN 4 WHEN 'r' THEN 1
           WHEN 'p' THEN 1 WHEN 'a' THEN 3 ELSE NULL END AS "UPDATE_RULE",
       CASE con.confdeltype
           WHEN 'c' THEN 0 WHEN 'n' THEN 2 WHEN 'd' THEN 4 WHEN 'r' THEN 1
           WHEN 'p' THEN 1 WHEN 'a' THEN 3 ELSE NULL END AS "DELETE_RULE",
       con.conname AS "FK_NAME", pkic.relname AS "PK_NAME",
       CASE WHEN con.condeferrable AND con.condeferred THEN 5
            WHEN con.condeferrable THEN 6 ELSE 7 END AS "DEFERRABILITY"
FROM pg_catalog.pg_namespace pkn, pg_catalog.pg_class pkc, pg_catalog.pg_attribute pka,
     pg_catalog.pg_namespace fkn, pg_catalog.pg_class fkc, pg_catalog.pg_attribute fka,
     pg_catalog.pg_constraint con, pg_catalog.generate_series(1, 32) pos(n),
     pg_catalog.pg_class pkic
WHERE pkn.oid = pkc.relnamespace AND pkc.oid = pka.attrelid
  AND pka.attnum = con.confkey[pos.n] AND con.confrelid = pkc.oid
  AND fkn.oid = fkc.relnamespace AND fkc.oid = fka.attrelid
  AND fka.attnum = con.conkey[pos.n] AND con.conrelid = fkc.oid
  AND con.contype = 'f' AND (pkic.relkind = 'i' OR pkic.relkind = 'I')
  AND pkic.oid = con.conindid
  AND fkn.nspname OPERATOR(pg_catalog.=) $1
  AND fkc.relname OPERATOR(pg_catalog.=) $2
ORDER BY pkn.nspname, pkc.relname, con.conname, pos.n;
```

</details>

`con.conkey[pos.n]` и `con.confkey[pos.n]` связывают столбцы по одинаковой позиции в ключе. [foreignKeys()](src/main/java/by/sadovnick/MetadataService.java#L97) группирует строки по `FK_NAME` и заполняет массивы `constrained_columns` и `referred_columns`. Здесь получено `"foreign_keys":[]`. Это означает, что сама `application` ни на кого не ссылается через внешний ключ. Чтобы проверить ссылки **на** неё из других таблиц, потребовался бы `getExportedKeys()`.

#### Отдельный пример. Получение схем через getSchemas()

Инструмент `jdbc_get_schemas` вызывает [MetadataService.schemas()](src/main/java/by/sadovnick/MetadataService.java#L23). Для него на отдельном соединении наблюдался следующий SQL. В шесть запросов `tableDetails()` он не входит.

```sql
SELECT nspname AS "TABLE_SCHEM", current_database() AS "TABLE_CATALOG"
FROM pg_catalog.pg_namespace
WHERE nspname <> 'pg_toast'
  AND (nspname OPERATOR(pg_catalog.!~) '^pg_temp_'
       OR nspname = (pg_catalog.current_schemas(true))[1])
  AND (nspname OPERATOR(pg_catalog.!~) '^pg_toast_temp_'
       OR nspname OPERATOR(pg_catalog.=) pg_catalog.replace(
           (pg_catalog.current_schemas(true))[1], 'pg_temp_', 'pg_toast_temp_'))
ORDER BY "TABLE_SCHEM";
```

`readNames(..., "TABLE_SCHEM")` извлекает только имена схем. В ответ MCP идёт JSON-массив строк. Столбец `TABLE_CATALOG` в этом ответе не используется.

<a id="resultset-metadata"></a>

### 7.2. ResultSetMetaData — как формируются ключи ответа

Теперь пройдём от SQL к JSON по второму пути. В отдельном соединении выполнили запрос из [вызова 2](#requests).

```sql
SELECT bundle_id AS "bundleId", platform, published
FROM public.application
ORDER BY bundle_id, platform;
```

Здесь текст SQL пришёл от клиента. [QueryService.runQuery()](src/main/java/by/sadovnick/QueryService.java#L24) передаёт его в `statement.executeQuery(sql)`. Далее PostgreSQL сообщает, какие поля будут в результате, и передаёт значения строк. Структура полей приходит в сообщении `RowDescription`, значения — в сообщениях `DataRow`. [Формат сообщений PostgreSQL 17](https://www.postgresql.org/docs/17/protocol-message-formats.html)

```text
PostgreSQL                  pgJDBC                           mcp-postgres
RowDescription(3) --------> QueryExecutorImpl.receiveFields()
                                  |
                                  v
                            Field[3] ----------------------> columnNames(...)
DataRow ------------------> PgResultSet -------------------> cellValue(...)
                                                                  |
                                                                  v
                                                     {"bundleId": "...", ...}
```

1. `QueryExecutorImpl.receiveFields()` читает для каждой позиции метку, OID исходной таблицы, номер её столбца, OID типа, длину, модификатор типа и формат передачи. Для полей результата создаётся массив `Field[]`.
2. Первый вызов `rows.getMetaData()` в [formatJson()](src/main/java/by/sadovnick/ResultFormatter.java#L43) вызывает `PgResultSet.createMetaData()`. Драйвер передаёт соединение и массив полей в `new PgResultSetMetaData(connection, fields)`. Объект сохраняется в текущем `PgResultSet`.
3. [columnNames()](src/main/java/by/sadovnick/ResultFormatter.java#L25) получает `getColumnCount()` из `fields.length`. Затем перебирает позиции JDBC от 1 до 3. В pgJDBC 42.7.15 `getColumnName(i)` делегирует вызов `getColumnLabel(i)`, который читает метку поля. Поэтому ключом становится именно `bundleId`. Для переносимого кода, которому нужна метка из `AS`, JDBC предоставляет [getColumnLabel()](https://docs.oracle.com/en/java/javase/25/docs/api/java.sql/java/sql/ResultSetMetaData.html).
4. Только после получения имён `formatJson()` вызывает `rows.next()`. Затем [cellValue()](src/main/java/by/sadovnick/ResultFormatter.java#L34) берёт **значение** через `rows.getObject(i)`. Значения принадлежат текущей строке `ResultSet`. Метаданные одни и те же для всех строк этого результата.

| Позиция JDBC | Столбец таблицы | Метка в выборке | Ключ JSON | Значение после изменения |
| ---: | --- | --- | --- | --- |
| 1 | `bundle_id` | `bundleId` | `"bundleId"` | `"by.sadovnick.com"` |
| 2 | `platform` | `platform` | `"platform"` | `"IOS"` |
| 3 | `published` | `published` | `"published"` | `"false"` |

**В этом проходе драйвер отправил только сам SELECT.** От начала до конца `formatJson()` новых SQL-команд в трассировке не появилось. При использовании `formatMarkdown()` метод `columnNames()` тот же.

#### Что происходит при пустой выборке

Выполнили ещё одну команду с тем же списком полей.

```sql
SELECT bundle_id AS "bundleId", platform, published
FROM public.application
WHERE FALSE;
```

Вызовы `rows.getMetaData().getColumnCount()` и `getColumnName(1)` вернули `3` и `bundleId`. При этом первая попытка `rows.next()` вернула `false`. Поэтому сервис может вывести заголовок Markdown даже при отсутствии строк. В JSON результатом будет `[]`.

#### Когда ResultSetMetaData всё-таки отправляет SQL

Для эксперимента после стандартного форматирования вызвали дополнительные методы на том же открытом `ResultSet`. **Этот код не входит в рабочий `ResultFormatter`.** Он показывает разницу между псевдонимом и исходным именем.

```java
ResultSetMetaData md = rows.getMetaData();
String label = md.getColumnName(1);          // bundleId
String type = md.getColumnTypeName(1);       // varchar, здесь появился ещё один SELECT
String table = md.getTableName(1);           // application
String base = md.unwrap(org.postgresql.PGResultSetMetaData.class)
                .getBaseColumnName(1);      // bundle_id
int nullable = md.isNullable(3);             // 0 = ResultSetMetaData.columnNoNulls
```

В этой версии драйвера `getColumnTypeName(1)` вызывает `isAutoIncrement(1)`, чтобы различать, в частности, `int4` и `serial`. Внутри `fetchFieldMetaData()` драйвер проверяет уже заполненные поля и кэш соединения. При первом вызове сведений не хватило, поэтому он сформировал **один запрос для трёх полей сразу**.

```sql
SELECT c.oid, a.attnum, a.attname, c.relname, n.nspname,
       a.attnotnull OR (t.typtype = 'd' AND t.typnotnull),
       a.attidentity != '' OR pg_catalog.pg_get_expr(d.adbin, d.adrelid) LIKE '%nextval(%'
FROM pg_catalog.pg_class c
JOIN pg_catalog.pg_namespace n ON (c.relnamespace = n.oid)
JOIN pg_catalog.pg_attribute a ON (c.oid = a.attrelid)
JOIN pg_catalog.pg_type t ON (a.atttypid = t.oid)
LEFT JOIN pg_catalog.pg_attrdef d ON (d.adrelid = a.attrelid AND d.adnum = a.attnum)
JOIN (
    SELECT 16744 AS oid, 3 AS attnum
    UNION ALL SELECT 16744, 4
    UNION ALL SELECT 16744, 5
) vals ON (c.oid OPERATOR(pg_catalog.=) vals.oid AND a.attnum = vals.attnum)
where c.oid OPERATOR(pg_catalog.=) ANY (ARRAY[16744]::pg_catalog.oid[]);
```

Число `16744` — внутренний идентификатор таблицы `public.application` на данном стенде в момент проверки. На другом стенде его можно узнать через `SELECT 'public.application'::regclass::oid`. Числа 3, 4 и 5 — номера полей **в таблице**, хотя в нашей выборке их позиции равны 1, 2 и 3. Именно по паре `(oid, attnum)` драйвер восстанавливает исходные имена столбцов.

После этого запроса `getColumnTypeName(2)`, `getColumnTypeName(3)`, `getTableName(1)`, [getBaseColumnName(1)](https://jdbc.postgresql.org/documentation/publicapi/org/postgresql/PGResultSetMetaData.html) и `isNullable(3)` не отправляли новый SQL. В кэше уже были данные для всех трёх полей. При следующем вызове инструмента [ConnectionFactory](src/main/java/by/sadovnick/ConnectionFactory.java#L38) откроет другое соединение, поэтому рассчитывать на сохранение этого кэша между вызовами нельзя.

### 7.3. Где поставить точки останова в отладчике

| Что проверить | Точки останова по порядку |
| --- | --- |
| Кто создаёт объект метаданных соединения | `PostgresTools.describeTable` → `ConnectionFactory.withConnection` → `PgConnection.getMetaData` → `PgDatabaseMetaData.<init>` |
| Когда запрос уходит в PostgreSQL | `MetadataService.tableDetails` → `findTables` → `PgDatabaseMetaData.getTables` → `QueryExecutorImpl.sendParse` |
| Где имя `bundle_id` превращается в ключ `bundleId` | `QueryService.runQuery` → `QueryExecutorImpl.receiveFields` → `PgResultSet.getMetaData` → `ResultFormatter.columnNames` → `PgResultSetMetaData.getColumnLabel` |
| Как отличить чтение из кэша от дополнительного SQL | `PgResultSetMetaData.fetchFieldMetaData` → `populateFieldsWithMetadata`. В эксперименте с `getColumnTypeName(1)` проследите, достигнет ли выполнение `stmt.executeQuery(sql.toString())` |

Для перехода в код драйвера в IDE используйте исходники зависимости `org.postgresql:postgresql:42.7.15`. Классы `PgConnection`, `PgDatabaseMetaData`, `PgResultSet` и `PgResultSetMetaData` находятся в пакете `org.postgresql.jdbc`, а `QueryExecutorImpl` — в `org.postgresql.core.v3`. Если отладчик автоматически вычисляет методы объекта, это может заранее заполнить кэш. Сравнивайте поведение на новом соединении.
