package cn.analyst;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.*;
import java.sql.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

class DatabaseDurabilityTest {

  @Test
  void acknowledgedCommitSurvivesImmediateProcessTermination()
    throws Exception {
    var config = new YamlPropertiesFactoryBean();
    config.setResources(new ClassPathResource("application-h2.yml"));
    String declaration = config
      .getObject()
      .getProperty("spring.datasource.url");
    String configuredDefault = declaration.substring(
      declaration.indexOf(':') + 1,
      declaration.length() - 1
    );
    Path base = Files.createDirectories(Path.of("../.runtime"));
    Path directory = Files.createTempDirectory(
      base,
      "durability-"
    ).toAbsolutePath();
    String url = configuredDefault.replaceFirst(
      "jdbc:h2:file:[^;]+",
      "jdbc:h2:file:" + directory.resolve("data").toString().replace('\\', '/')
    );
    String java = Path.of(
      System.getProperty("java.home"),
      "bin",
      "java.exe"
    ).toString();
    Process child = new ProcessBuilder(
      java,
      "-cp",
      System.getProperty("java.class.path"),
      DatabaseCrashFixture.class.getName(),
      url
    )
      .redirectErrorStream(true)
      .redirectOutput(directory.resolve("child.log").toFile())
      .start();
    assertTrue(
      child.waitFor(15, TimeUnit.SECONDS),
      "Child JVM did not terminate"
    );
    assertEquals(
      0,
      child.exitValue(),
      Files.readString(directory.resolve("child.log"))
    );
    int count = 0;
    try (
      var connection = DriverManager.getConnection(url, "sa", "");
      var statement = connection.createStatement()
    ) {
      try (
        var result = statement.executeQuery(
          "SELECT COUNT(*) FROM durable_probe"
        )
      ) {
        result.next();
        count = result.getInt(1);
      } catch (SQLException missingUnflushedTable) {
        count = 0;
      }
    }
    assertEquals(
      1,
      count,
      "An acknowledged database commit must survive a JVM halt"
    );
  }
}
