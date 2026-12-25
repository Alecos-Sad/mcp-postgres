# Proposal

## Why

Проект переходит с Quarkus и Java 21 на Spring Boot и Java 25. Клиенты запускают сервер как дочерний процесс, поэтому при смене платформы важно сохранить обмен по stdio и результаты всех семи инструментов PostgreSQL.

## What Changes

- **BREAKING** Для сборки и запуска потребуется JDK 25. Обновим Gradle Wrapper, заменим Quarkus и Quarkiverse MCP на Spring Boot и Spring AI MCP Server.
- **BREAKING** В едином внешнем `stands.properties` перейдём от префиксов `%local.`, `%dev.`, `%ift.` к секциям Spring с явным профилем. Заменим аргументы запуска `-Dquarkus.*` на `-Dspring.*`. Адаптер старого формата не предусмотрен.
- Сохраним `run.sh`, имя исполняемого JAR в корне проекта и диагностику в `jdbc-server.log`. В stdout останутся только сообщения JSON-RPC.
- Закрепим поведение MCP тестами на уровне процесса, включая схемы аргументов, форматы JSON и Markdown и продолжение сессии после ошибки SQL.

## Capabilities

### New Capabilities

- `mcp-stdio-server` — сборка, запуск, жизненный цикл stdio-сессии и разделение протокола и диагностики.
- `jdbc-connection-profiles` — выбор стенда из общего файла и переопределение параметров на один вызов.
- `postgres-tools` — контракт семи инструментов, метаданные, результаты SQL и ошибки.

### Modified Capabilities

## Impact

Изменятся Gradle Wrapper, настройки сборки, Java-код в `by.sadovnick`, ресурсы приложения и тесты. Обновим `stands-example.properties`, README и AGENTS.md. Сборка обновит отслеживаемый Git корневой JAR.

Для каждого клиента нужно согласованно обновить JVM, аргументы запуска и локальный файл стендов. Файл останется вне Git. Схема PostgreSQL, права ролей и набор доступных SQL-операций сохранятся.
