package by.sadovnick;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ResultFormatter {
    private static final Logger log = LoggerFactory.getLogger(ResultFormatter.class);
    private final JsonMapper mapper;
    private final int maxLongData;

    ResultFormatter(JsonMapper mapper, int maxLongData) {
        this.mapper = mapper;
        this.maxLongData = maxLongData;
    }

    private List<String> columnNames(ResultSetMetaData metadata) throws SQLException {
        List<String> names = new ArrayList<>();
        int count = metadata.getColumnCount();
        for (int i = 1; i <= count; i++) {
            names.add(metadata.getColumnName(i));
        }
        return names;
    }

    private String cellValue(ResultSet rows, int column) throws SQLException {
        Object value = rows.getObject(column);
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.length() > maxLongData ? text.substring(0, maxLongData) : text;
    }

    String formatJson(ResultSet rows, int maxRows) throws SQLException {
        List<String> names = columnNames(rows.getMetaData());
        List<Map<String, String>> result = new ArrayList<>();
        while (result.size() < maxRows && rows.next()) {
            Map<String, String> row = new LinkedHashMap<>();
            for (int i = 0; i < names.size(); i++) {
                row.put(names.get(i), cellValue(rows, i + 1));
            }
            result.add(row);
        }
        log.debug("Formatted JSON rows={}", result.size());
        return mapper.writeValueAsString(result);
    }

    String formatMarkdown(ResultSet rows, int maxRows) throws SQLException {
        List<String> names = columnNames(rows.getMetaData());
        StringBuilder result = new StringBuilder("| ").append(String.join(" | ", names)).append(" |\n");
        result.append("|").append(" --- |".repeat(names.size())).append("\n");
        int rowCount = 0;
        while (rowCount < maxRows && rows.next()) {
            result.append("| ");
            for (int i = 1; i <= names.size(); i++) {
                String value = cellValue(rows, i);
                result.append(value == null ? "" : value).append(" | ");
            }
            result.append("\n");
            rowCount++;
        }
        log.debug("Formatted Markdown rows={}", rowCount);
        return result.toString();
    }
}
