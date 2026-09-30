package org.traccar.api.resource;

import liquibase.Contexts;
import liquibase.LabelExpression;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.LiquibaseException;
import liquibase.resource.DirectoryResourceAccessor;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class UserDeviceUniqueMigrationTest {

    @Test
    void migrationAppliesWhenTableHasNoDuplicatePairs() throws Exception {
        String url = url();
        try (Connection connection = DriverManager.getConnection(url)) {
            createTable(connection);
            connection.createStatement().executeUpdate("INSERT INTO tc_user_device VALUES (1, 1)");
        }
        applyMigration(url);
        try (Connection connection = DriverManager.getConnection(url)) {
            assertTrue(hasUniqueConstraint(connection));
            assertThrows(SQLException.class,
                    () -> connection.createStatement().executeUpdate("INSERT INTO tc_user_device VALUES (1, 1)"));
            assertEquals(1, countRows(connection));
        }
    }

    @Test
    void migrationFailsWithoutChangingPreExistingDuplicates() throws Exception {
        String url = url();
        try (Connection connection = DriverManager.getConnection(url)) {
            createTable(connection);
            connection.createStatement().executeUpdate("INSERT INTO tc_user_device VALUES (1, 1), (1, 1)");
        }
        assertThrows(LiquibaseException.class, () -> applyMigration(url));
        try (Connection connection = DriverManager.getConnection(url)) {
            assertEquals(2, countRows(connection));
            assertTrue(!hasUniqueConstraint(connection));
        }
    }

    private String url() {
        String name = "permission_" + UUID.randomUUID().toString().replace("-", "");
        return "jdbc:h2:mem:" + name + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
    }

    private void createTable(Connection connection) throws SQLException {
        connection.createStatement().execute("CREATE TABLE tc_user_device (userid INT NOT NULL, deviceid INT NOT NULL)");
    }

    private void applyMigration(String url) throws Exception {
        try (Connection connection = DriverManager.getConnection(url)) {
            var database = DatabaseFactory.getInstance()
                    .findCorrectDatabaseImplementation(new JdbcConnection(connection));
            var accessor = new DirectoryResourceAccessor(Path.of("schema"));
            try (var liquibase = new Liquibase(
                    "changelog-6.16.1-kersting-user-device-unique.xml", accessor, database)) {
                liquibase.update(new Contexts(), new LabelExpression());
            }
        }
    }

    private boolean hasUniqueConstraint(Connection connection) throws SQLException {
        try (var statement = connection.prepareStatement(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS "
                        + "WHERE CONSTRAINT_NAME = ? AND CONSTRAINT_TYPE = 'UNIQUE'")) {
            statement.setString(1, UserDevicePermissionService.UNIQUE_CONSTRAINT.toUpperCase());
            try (var result = statement.executeQuery()) {
                result.next();
                return result.getInt(1) == 1;
            }
        }
    }

    private int countRows(Connection connection) throws SQLException {
        try (var result = connection.createStatement().executeQuery("SELECT COUNT(*) FROM tc_user_device")) {
            result.next();
            return result.getInt(1);
        }
    }
}
