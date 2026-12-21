package cn.analyst.tools;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import org.flywaydb.core.Flyway;

/** Offline, non-destructive H2 to MySQL migration. Never starts the web application. */
public final class DatabaseMigration {

  private DatabaseMigration() {}

  private record Table(String name, String columns, String order) {}

  private static final List<Table> TABLES = List.of(
    new Table("app_resource", "id,kind,archived,payload,updated_at", "id,kind"),
    new Table(
      "request_key",
      "scope,request_key,digest,resource_id,state,response_json",
      "scope,request_key"
    ),
    new Table(
      "analysis_event",
      "analysis_id,event_id,payload",
      "analysis_id,event_id"
    )
  );

  public static void main(String[] args) throws Exception {
    Properties config = new Properties();
    if (args.length != 1) throw new IllegalArgumentException(
      "Pass the private database.properties path"
    );
    try (
      var input = Files.newBufferedReader(
        Path.of(args[0]),
        StandardCharsets.UTF_8
      )
    ) {
      config.load(input);
    }
    String url = required(config, "spring.datasource.url");
    if (!url.startsWith("jdbc:mysql:")) throw new IllegalArgumentException(
      "Target must be MySQL"
    );
    String username = required(config, "spring.datasource.username");
    String password = required(config, "spring.datasource.password");
    String sourceUrl = System.getenv("MIGRATION_SOURCE_URL");
    if (
      sourceUrl == null ||
      !sourceUrl.startsWith("jdbc:h2:file:") ||
      !sourceUrl.contains("IFEXISTS=TRUE") ||
      !sourceUrl.contains("ACCESS_MODE_DATA=r")
    ) throw new IllegalArgumentException(
      "Source must be an existing read-only H2 file"
    );
    // Connect to the existing source before creating any target schema.
    try (Connection source = DriverManager.getConnection(sourceUrl, "sa", "")) {
      Flyway.configure()
        .dataSource(url, username, password)
        .locations("classpath:db/migration")
        .load()
        .migrate();
      try (
        Connection target = DriverManager.getConnection(url, username, password)
      ) {
        Map<String, Long> counts = copy(source, target);
        counts.forEach((table, count) ->
          System.out.println(table + ": " + count + " verified rows")
        );
        System.out.println(
          "Migration committed. Source H2 database was not changed."
        );
      }
    }
  }

  private static String required(Properties config, String name) {
    String value = config.getProperty(name);
    if (value == null || value.isBlank()) throw new IllegalArgumentException(
      "Missing property: " + name
    );
    return value;
  }

  public static Map<String, Long> copy(Connection source, Connection target)
    throws Exception {
    for (Table table : TABLES) {
      if (count(target, table.name()) != 0) throw new IllegalStateException(
        "Target business tables must be empty; existing data will not be overwritten"
      );
    }
    Map<String, Long> counts = new LinkedHashMap<>();
    target.setAutoCommit(false);
    try {
      for (Table table : TABLES) {
        String placeholders = String.join(
          ",",
          Collections.nCopies(table.columns().split(",").length, "?")
        );
        try (
          Statement statement = source.createStatement();
          ResultSet rows = statement.executeQuery(
            "SELECT " + table.columns() + " FROM " + table.name()
          );
          PreparedStatement insert = target.prepareStatement(
            "INSERT INTO " +
            table.name() +
            " (" +
            table.columns() +
            ") VALUES (" +
            placeholders +
            ")"
          )
        ) {
          long copied = 0;
          while (rows.next()) {
            int columnCount = rows.getMetaData().getColumnCount();
            for (int column = 1; column <= columnCount; column++) {
              if (
                table.name().equals("app_resource") && column == 3
              ) insert.setBoolean(column, rows.getBoolean(column));
              else if (
                table.name().equals("analysis_event") && column == 2
              ) insert.setLong(column, rows.getLong(column));
              else insert.setString(column, rows.getString(column));
            }
            insert.addBatch();
            if (++copied % 200 == 0) insert.executeBatch();
          }
          insert.executeBatch();
          counts.put(table.name(), copied);
        }
        if (
          count(target, table.name()) != counts.get(table.name()) ||
          !Arrays.equals(digest(source, table), digest(target, table))
        ) throw new IllegalStateException(
          "Row count or content verification failed: " + table.name()
        );
      }
      target.commit();
      return counts;
    } catch (Exception failure) {
      target.rollback();
      throw failure;
    } finally {
      target.setAutoCommit(true);
    }
  }

  private static long count(Connection connection, String table)
    throws SQLException {
    try (
      Statement statement = connection.createStatement();
      ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM " + table)
    ) {
      result.next();
      return result.getLong(1);
    }
  }

  private static byte[] digest(Connection connection, Table table)
    throws Exception {
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    try (
      Statement statement = connection.createStatement();
      ResultSet rows = statement.executeQuery(
        "SELECT " +
        table.columns() +
        " FROM " +
        table.name() +
        " ORDER BY " +
        table.order()
      )
    ) {
      while (rows.next()) {
        for (
          int column = 1;
          column <= rows.getMetaData().getColumnCount();
          column++
        ) {
          String value = table.name().equals("app_resource") && column == 3
            ? Boolean.toString(rows.getBoolean(column))
            : rows.getString(column);
          byte[] bytes = value == null
            ? new byte[0]
            : value.getBytes(StandardCharsets.UTF_8);
          digest.update((byte) (value == null ? 0 : 1));
          digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
          digest.update(bytes);
        }
      }
    }
    return digest.digest();
  }
}
