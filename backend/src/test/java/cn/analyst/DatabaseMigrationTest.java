package cn.analyst;

import static org.junit.jupiter.api.Assertions.*;

import cn.analyst.tools.DatabaseMigration;
import java.sql.*;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

class DatabaseMigrationTest {

  Connection database() throws Exception {
    String url =
      "jdbc:h2:mem:migration-" +
      UUID.randomUUID() +
      ";MODE=MySQL;DB_CLOSE_DELAY=-1";
    Flyway.configure().dataSource(url, "sa", "").load().migrate();
    return DriverManager.getConnection(url, "sa", "");
  }

  void populate(Connection source) throws Exception {
    try (var statement = source.createStatement()) {
      statement.executeUpdate(
        "INSERT INTO app_resource VALUES ('id','analysis',FALSE,'{\"text\":\"中文😀\"}','2026-12-07T00:00:00Z')"
      );
      statement.executeUpdate(
        "INSERT INTO app_resource VALUES ('id','report',TRUE,'{\"value\":null}','2026-12-07T00:00:00Z')"
      );
      statement.executeUpdate(
        "INSERT INTO request_key VALUES ('fetch','CaseKey','hash','id','COMPLETED',NULL)"
      );
      statement.executeUpdate(
        "INSERT INTO request_key VALUES ('fetch','casekey','hash2','id2','UNKNOWN','{}')"
      );
      statement.executeUpdate(
        "INSERT INTO analysis_event VALUES ('id',2147483648,'{\"event\":\"completed\"}')"
      );
    }
  }

  long count(Connection connection, String table) throws Exception {
    try (
      var statement = connection.createStatement();
      var rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)
    ) {
      rows.next();
      return rows.getLong(1);
    }
  }

  @Test
  void migratesAllResourceKindsArchivesNullReceiptsUnicodeAndLongEventIds()
    throws Exception {
    try (var source = database(); var target = database()) {
      populate(source);
      var counts = DatabaseMigration.copy(source, target);
      assertEquals(2L, counts.get("app_resource"));
      assertEquals(2L, counts.get("request_key"));
      assertEquals(1L, counts.get("analysis_event"));
      assertEquals(2L, count(source, "app_resource"));
      try (
        var statement = target.createStatement();
        var rows = statement.executeQuery(
          "SELECT archived,payload FROM app_resource WHERE kind='report'"
        )
      ) {
        assertTrue(rows.next());
        assertTrue(rows.getBoolean(1));
        assertEquals("{\"value\":null}", rows.getString(2));
      }
    }
  }

  @Test
  void nonemptyTargetIsRejectedWithoutChangingEitherDatabase()
    throws Exception {
    try (var source = database(); var target = database()) {
      populate(source);
      populate(target);
      assertThrows(IllegalStateException.class, () ->
        DatabaseMigration.copy(source, target)
      );
      assertEquals(2L, count(target, "app_resource"));
      assertEquals(2L, count(source, "app_resource"));
    }
  }

  @Test
  void failureInLastTableRollsBackEarlierTableCopies() throws Exception {
    try (var source = database(); var target = database()) {
      populate(source);
      target
        .createStatement()
        .execute("ALTER TABLE analysis_event ALTER COLUMN payload VARCHAR(2)");
      assertThrows(SQLException.class, () ->
        DatabaseMigration.copy(source, target)
      );
      assertEquals(0L, count(target, "app_resource"));
      assertEquals(0L, count(target, "request_key"));
      assertEquals(2L, count(source, "app_resource"));
    }
  }
}
