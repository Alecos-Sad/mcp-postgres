package by.sadovnick;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

@Service
public class QueryService {
    private static final Logger log = LoggerFactory.getLogger(QueryService.class);
    enum Format { JSON, MARKDOWN }

    private final ResultFormatter formatter;

    public QueryService(JsonMapper mapper, JdbcProperties properties) {
        formatter = new ResultFormatter(mapper, properties.maxLongData());
    }

    String runQuery(Connection connection, String sql, int maxRows, Format format) throws SQLException {
        log.debug("Executing statement format={} maxRows={}", format, maxRows);
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            return switch (format) {
                case JSON -> formatter.formatJson(rows, maxRows);
                case MARKDOWN -> formatter.formatMarkdown(rows, maxRows);
            };
        }
    }
}
