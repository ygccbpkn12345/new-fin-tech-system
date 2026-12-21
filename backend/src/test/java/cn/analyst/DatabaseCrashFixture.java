package cn.analyst;

import java.sql.DriverManager;

/** A separate JVM intentionally halts without closing its JDBC connection. */
public class DatabaseCrashFixture {

  public static void main(String[] args) throws Exception {
    var connection = DriverManager.getConnection(args[0], "sa", "");
    connection
      .createStatement()
      .execute("CREATE TABLE durable_probe(id INTEGER PRIMARY KEY)");
    connection
      .createStatement()
      .executeUpdate("INSERT INTO durable_probe(id) VALUES(1)");
    Runtime.getRuntime().halt(0);
  }
}
