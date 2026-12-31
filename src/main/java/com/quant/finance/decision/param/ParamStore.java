package com.quant.finance.decision.param;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** app_param through plain SQL, as ExecutionEngine reads it: both engines share the table, one scope each. */
@Repository
public class ParamStore {

    private static final RowMapper<ParamRow> ROW = (rs, rowNum) -> new ParamRow(
            rs.getString("scope"),
            rs.getString("param_key"),
            rs.getString("param_value"),
            rs.getString("updated_by"),
            rs.getTimestamp("updated_at") == null
                    ? null
                    : rs.getTimestamp("updated_at").toLocalDateTime());

    private final JdbcTemplate jdbc;
    private final String table;

    public ParamStore(JdbcTemplate jdbc, Environment environment) {
        this.jdbc = jdbc;
        String schema = environment.getProperty("spring.jpa.properties.hibernate.default_schema", "");
        this.table = schema.isBlank() ? "app_param" : schema.trim() + ".app_param";
    }

    public List<ParamRow> findByScope(String scope) {
        return jdbc.query(
                "SELECT scope, param_key, param_value, updated_by, updated_at FROM " + table + " WHERE scope = ?",
                ROW,
                scope);
    }

    /** Inserts the row, or updates the value of the one already there for its scope and key. */
    public void save(String scope, String key, String value, String description, String user) {
        jdbc.update(
                "INSERT INTO " + table
                        + " (scope, param_key, param_value, description, updated_by, updated_at) VALUES (?, ?, ?, ?, ?, ?)"
                        + " ON CONFLICT (scope, param_key) DO UPDATE SET param_value = EXCLUDED.param_value,"
                        + " updated_by = EXCLUDED.updated_by, updated_at = EXCLUDED.updated_at",
                scope,
                key,
                value,
                description,
                user,
                Timestamp.valueOf(LocalDateTime.now()));
    }

    public void delete(String scope, String key) {
        jdbc.update("DELETE FROM " + table + " WHERE scope = ? AND param_key = ?", scope, key);
    }
}
