package by.sadovnick;

import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class MetadataService {
    private final JsonMapper mapper;

    public MetadataService(JsonMapper mapper) {
        this.mapper = mapper;
    }

    public String schemas(DatabaseMetaData metadata) throws SQLException {
        return mapper.writeValueAsString(readNames(metadata.getSchemas(), "TABLE_SCHEM"));
    }

    private List<String> readNames(ResultSet rows, String column) throws SQLException {
        List<String> names = new ArrayList<>();
        try (rows) {
            while (rows.next()) {
                names.add(rows.getString(column));
            }
        }
        return names;
    }

    private ResultSet findTables(DatabaseMetaData metadata, String schema, String table) throws SQLException {
        return metadata.getTables(null, schema == null ? "%" : schema, table, new String[]{"TABLE"});
    }

    private Map<String, Object> tableIdentity(ResultSet row) throws SQLException {
        Map<String, Object> table = new HashMap<>();
        table.put("TABLE_CAT", row.getString("TABLE_CAT"));
        table.put("TABLE_SCHEM", row.getString("TABLE_SCHEM"));
        table.put("TABLE_NAME", row.getString("TABLE_NAME"));
        return table;
    }

    public String listTables(DatabaseMetaData metadata, String schema, String substring)
            throws SQLException {
        List<Map<String, Object>> tables = new ArrayList<>();
        try (ResultSet rows = findTables(metadata, schema, "%")) {
            while (rows.next()) {
                if (rows.getString("TABLE_NAME").contains(substring)) {
                    tables.add(tableIdentity(rows));
                }
            }
        }
        return mapper.writeValueAsString(tables);
    }

    public String tableDetails(DatabaseMetaData metadata, String schema, String table)
            throws SQLException {
        try (ResultSet rows = findTables(metadata, schema, table)) {
            if (!rows.next()) {
                return "{}";
            }
            String catalog = rows.getString("TABLE_CAT");
            String schemaName = rows.getString("TABLE_SCHEM");
            String name = rows.getString("TABLE_NAME");
            List<String> primaryKeys = readNames(metadata.getPrimaryKeys(catalog, schemaName, name), "COLUMN_NAME");
            Map<String, Object> result = tableIdentity(rows);
            result.put("columns", columns(metadata.getColumns(catalog, schemaName, name, null), primaryKeys));
            result.put("primary_keys", primaryKeys);
            result.put("foreign_keys", foreignKeys(metadata.getImportedKeys(catalog, schemaName, name)));
            return mapper.writeValueAsString(result);
        }
    }

    private List<ObjectNode> columns(ResultSet rows, List<String> primaryKeys) throws SQLException {
        List<ObjectNode> columns = new ArrayList<>();
        try (rows) {
            while (rows.next()) {
                String name = rows.getString("COLUMN_NAME");
                columns.add(mapper.createObjectNode()
                        .put("name", name)
                        .put("type", rows.getString("TYPE_NAME"))
                        .put("column_size", rows.getInt("COLUMN_SIZE"))
                        .put("num_prec_radix", rows.getInt("NUM_PREC_RADIX"))
                        .put("default", rows.getString("COLUMN_DEF"))
                        .put("primary_key", primaryKeys.contains(name)));
            }
        }
        return columns;
    }

    private List<ObjectNode> foreignKeys(ResultSet rows) throws SQLException {
        Map<String, ObjectNode> keys = new HashMap<>();
        try (rows) {
            while (rows.next()) {
                String name = rows.getString("FK_NAME");
                ObjectNode key = keys.get(name);
                if (key == null) {
                    key = mapper.createObjectNode()
                            .put("name", name)
                            .put("referred_cat", rows.getString("PKTABLE_CAT"))
                            .put("referred_schem", rows.getString("PKTABLE_SCHEM"))
                            .put("referred_table", rows.getString("PKTABLE_NAME"));
                    key.putObject("options");
                    keys.put(name, key);
                }
                key.withArray("constrained_columns").add(rows.getString("FKCOLUMN_NAME"));
                key.withArray("referred_columns").add(rows.getString("PKCOLUMN_NAME"));
            }
        }
        return new ArrayList<>(keys.values());
    }
}
