package by.sadovnick;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

@Component
public class ConnectionFactory {
    private static final Logger log = LoggerFactory.getLogger(ConnectionFactory.class);
    private final JdbcProperties defaults;
    private final Opener opener;

    @Autowired
    public ConnectionFactory(JdbcProperties defaults) {
        this(defaults, DriverManager::getConnection);
    }

    ConnectionFactory(JdbcProperties defaults, Opener opener) {
        this.defaults = defaults;
        this.opener = opener;
    }

    @FunctionalInterface
    interface Opener {
        Connection open(String url, String user, String password) throws SQLException;
    }

    @FunctionalInterface
    interface Operation {
        String execute(Connection connection) throws SQLException;
    }

    String withConnection(String user, String password, String url, Operation operation) throws SQLException {
        try (Connection connection = opener.open(
                url == null ? defaults.url() : url,
                user == null ? defaults.user() : user,
                password == null ? defaults.password() : password)) {
            log.debug("JDBC connection opened");
            return operation.execute(connection);
        }
    }
}
