package cn.analyst.market;

import cn.analyst.common.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/market")
public class MarketController {

  private final MarketMapper mapper;

  public MarketController(MarketMapper mapper) {
    this.mapper = mapper;
  }

  @GetMapping("/stocks")
  public Object stocks(
    @RequestParam(defaultValue = "") String keyword,
    @RequestParam(defaultValue = "1") int page,
    @RequestParam(defaultValue = "10") int size
  ) {
    Input.page(page, size);
    String q = keyword.trim().toUpperCase(Locale.ROOT);
    if (
      q.length() > 80 || q.contains("%") || q.contains("_") || q.contains("\\")
    ) throw ApiException.invalid("请输入代码、名称或拼音");
    var items = mapper
      .stocks(q, size, (long) (page - 1) * size)
      .stream()
      .map(s -> {
        var recent = Json.arr();
        if (s.previousClose() != null) recent.add(
          Json.obj("date", s.previous(), "close", s.previousClose())
        );
        if (s.closePrice() != null) recent.add(
          Json.obj("date", s.latest(), "close", s.closePrice())
        );
        return Json.obj(
          "stockCode",
          s.code(),
          "stockName",
          s.name(),
          "exchange",
          s.exchange(),
          "recentQuotes",
          recent,
          "updatedAt",
          s.syncedAt(),
          "errorMessage",
          s.error()
        );
      })
      .toList();
    return new Stocks(items, mapper.count(q), page, size, mapper.latest());
  }

  public record Stocks(
    List<?> items,
    int total,
    int page,
    int size,
    MarketMapper.Sync sync
  ) {}

  @GetMapping("/stocks/{code}/bars")
  public Object bars(
    @PathVariable String code,
    @RequestParam(defaultValue = "1") int page,
    @RequestParam(defaultValue = "250") int size
  ) {
    Input.code(code);
    if (page < 1 || size < 1 || size > 500) throw ApiException.invalid(
      "每页可读取 1 至 500 条日线"
    );
    return Map.of(
      "items",
      mapper.bars(code, size, (long) (page - 1) * size),
      "total",
      mapper.barCount(code),
      "page",
      page,
      "size",
      size
    );
  }
}
