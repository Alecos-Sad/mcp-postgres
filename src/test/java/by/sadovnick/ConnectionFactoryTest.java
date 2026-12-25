package by.sadovnick;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ConnectionFactoryTest {
    @Test
    void overridesAreIndependentAndScopedToOneCall() throws SQLException {
        var opener = mock(ConnectionFactory.Opener.class);
        var factory = new ConnectionFactory(new JdbcProperties("url", "user", "secret", 100), opener);
        var connection = mock(Connection.class);
        when(opener.open(anyString(), anyString(), anyString())).thenReturn(connection);
        factory.withConnection("other", null, null, c -> "ok");
        verify(opener).open("url", "other", "secret");
        factory.withConnection(null, "new", null, c -> "ok");
        verify(opener).open("url", "user", "new");
        factory.withConnection(null, null, "another", c -> "ok");
        verify(opener).open("another", "user", "secret");
        assertThrows(SQLException.class, () -> factory.withConnection("other", "new", "another", c -> {
            throw new SQLException();
        }));
        verify(opener).open("another", "other", "new");
        assertEquals("ok", factory.withConnection(null, null, null, c -> "ok"));
        verify(opener).open("url", "user", "secret");
        verify(connection, times(5)).close();
    }
}
