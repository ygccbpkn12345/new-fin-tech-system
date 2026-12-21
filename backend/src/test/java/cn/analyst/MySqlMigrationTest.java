package cn.analyst;

import static org.junit.jupiter.api.Assertions.*;

import cn.analyst.tools.DatabaseMigration;
import java.sql.*;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/** Opt-in integration check in a unique, disposable schema on a real MySQL server. */
@EnabledIfEnvironmentVariable(named = "MYSQL_INTEGRATION", matches = "true")
class MySqlMigrationTest {

  @Test
  void realMysqlPreservesHistoryUnicodeArchivesAndCaseSensitiveKeys()
    throws Exception {
    String username = System.getenv("MYSQL_TEST_USERNAME");
    String password = System.getenv("MYSQL_TEST_PASSWORD");
    String schema =
      "analyst_refactor_check_" + UUID.randomUUID().toString().replace("-", "");
    int port = Integer.parseInt(
      System.getenv().getOrDefault("MYSQL_TEST_PORT", "3306")
    );
    String base = "jdbc:mysql://127.0.0.1:" + port + "/";
    String options =
      "?useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC";
    try (
      var admin = DriverManager.getConnection(
        base + options,
        username,
        password
      )
    ) {
      admin
        .createStatement()
        .execute(
          "CREATE DATABASE " +
          schema +
          " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin"
        );
      try {
        String targetUrl = base + schema + options;
        Flyway.configure()
          .dataSource(targetUrl, username, password)
          .load()
          .migrate();
        var fixture = new DatabaseMigrationTest();
        try (
          var source = fixture.database();
          var target = DriverManager.getConnection(
            targetUrl,
            username,
            password
          )
        ) {
          fixture.populate(source);
          var counts = DatabaseMigration.copy(source, target);
          assertEquals(2L, counts.get("app_resource"));
          assertEquals(2L, counts.get("request_key"));
          assertEquals(1L, counts.get("analysis_event"));
          try (
            var statement = target.createStatement();
            var rows = statement.executeQuery(
              "SELECT COUNT(*) FROM request_key WHERE request_key='CaseKey'"
            )
          ) {
            assertTrue(rows.next());
            assertEquals(1, rows.getInt(1));
          }
          assertThrows(IllegalStateException.class, () ->
            DatabaseMigration.copy(source, target)
          );
        }
      } finally {
        admin.createStatement().execute("DROP DATABASE " + schema);
      }
    }
  }
}
