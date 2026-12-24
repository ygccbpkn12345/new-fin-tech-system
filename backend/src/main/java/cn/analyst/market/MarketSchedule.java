package cn.analyst.market;

import cn.analyst.common.Json;
import java.net.URI;
import java.nio.file.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("mysql")
@ConditionalOnProperty(name = "market.sync.enabled", matchIfMissing = true)
public class MarketSchedule {

  private static final Logger LOG = LoggerFactory.getLogger(
    MarketSchedule.class
  );
  private final DataSourceProperties db;
  private final Path worker;
  private final String interpreter;
  private final java.util.Map<String, Process> active =
    new java.util.HashMap<>();

  public MarketSchedule(
    DataSourceProperties db,
    @Value("${market.worker-dir:../python-worker}") String directory,
    @Value("${market.python:}") String python
  ) {
    this.db = db;
    worker = Path.of(directory).toAbsolutePath().normalize();
    String executable = System.getProperty("os.name").startsWith("Windows")
      ? "Scripts/python.exe"
      : "bin/python";
    interpreter = python.isBlank()
      ? worker.resolve(".venv").resolve(executable).toString()
      : python;
  }

  // Start-up catch-up, without blocking Spring's task polling or SSE.
  @Scheduled(initialDelay = 60000, fixedDelay = 86400000)
  public void catchUp() {
    start();
  }

  @Scheduled(
    cron = "${market.sync.cron:0 10 17,20,22 * * MON-FRI}",
    zone = "Asia/Shanghai"
  )
  public void start() {
    launch("services.market_sync");
  }

  @Scheduled(initialDelay = 90000, fixedDelay = 86400000)
  @Scheduled(
    cron = "${company.sync.cron:0 40 17,20,22 * * *}",
    zone = "Asia/Shanghai"
  )
  public void companies() {
    launch("services.company_sync");
  }

  @Scheduled(
    initialDelayString = "${finance.sync.delay-ms:120000}",
    fixedDelay = 86400000
  )
  @Scheduled(
    cron = "${finance.sync.cron:0 15 19,22 * * *}",
    zone = "Asia/Shanghai"
  )
  public void financials() {
    launch("services.finance_sync");
  }

  @Scheduled(
    initialDelayString = "${announcement.sync.delay-ms:180000}",
    fixedDelay = 86400000
  )
  @Scheduled(
    cron = "${announcement.sync.cron:0 35 8,12,18,22 * * *}",
    zone = "Asia/Shanghai"
  )
  public void announcements() {
    launch("services.announcement_sync");
  }

  @Scheduled(
    initialDelayString = "${news.sync.delay-ms:90000}",
    fixedDelayString = "${news.sync.interval-ms:900000}"
  )
  public void news() {
    launch("services.news_sync");
  }

  @Scheduled(
    initialDelayString = "${chain.sync.delay-ms:210000}",
    fixedDelayString = "${chain.sync.interval-ms:3600000}"
  )
  public void supplyChain() {
    launch("services.chain_sync");
  }

  private synchronized void launch(String module) {
    var current = active.get(module);
    if (current != null && current.isAlive()) return;
    URI url = URI.create(db.getUrl().substring("jdbc:".length()));
    if (
      !"/new_fin_tech_system".equals(url.getPath()) ||
      !("127.0.0.1".equals(url.getHost()) || "localhost".equals(url.getHost()))
    ) {
      LOG.warn("Market sync requires the dedicated local MySQL schema");
      return;
    }
    try {
      var process = new ProcessBuilder(interpreter, "-m", module)
        .directory(worker.toFile())
        .redirectOutput(ProcessBuilder.Redirect.INHERIT)
        .redirectError(ProcessBuilder.Redirect.INHERIT)
        .start();
      active.put(module, process);
      process
        .onExit()
        .thenAccept(p -> {
          if (p.exitValue() != 0) LOG.warn(
            "{} exited with status {}",
            module,
            p.exitValue()
          );
        });
      try (var input = process.getOutputStream()) {
        Json.M.writeValue(
          input,
          Json.obj(
            "host",
            url.getHost(),
            "port",
            url.getPort() < 0 ? 3306 : url.getPort(),
            "database",
            "new_fin_tech_system",
            "user",
            db.getUsername(),
            "password",
            db.getPassword()
          )
        );
      }
    } catch (java.io.IOException e) {
      LOG.error(
        "Cannot start market sync. Check market.worker-dir and market.python.",
        e
      );
    }
  }
}
