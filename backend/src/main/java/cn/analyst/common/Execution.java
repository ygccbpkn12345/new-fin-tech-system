package cn.analyst.common;

import java.util.concurrent.*;
import org.springframework.context.annotation.*;

@Configuration
public class Execution {

  @Bean(destroyMethod = "shutdownNow")
  @Primary
  ExecutorService workerExecutor() {
    return Executors.newFixedThreadPool(6, r -> {
      Thread t = new Thread(r, "analyst-background");
      t.setDaemon(true);
      return t;
    });
  }

  @Bean(name = "sseExecutor", destroyMethod = "shutdownNow")
  ExecutorService sseExecutor() {
    return new ThreadPoolExecutor(
      0,
      16,
      60,
      TimeUnit.SECONDS,
      new SynchronousQueue<>(),
      r -> {
        Thread t = new Thread(r, "analyst-events");
        t.setDaemon(true);
        return t;
      }
    );
  }
}
