package cn.analyst.market;

import cn.analyst.common.ApiException;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/news")
public class NewsController {

  private final JdbcTemplate db;

  public NewsController(JdbcTemplate db) {
    this.db = db;
  }

  record Article(
    String id,
    String title,
    String summary,
    String source,
    String url,
    String kind,
    String published,
    List<String> sectors,
    List<String> companies
  ) {}

  record Sync(String channel, String state, String checked, int added) {}

  record Page(
    List<Article> items,
    int total,
    List<String> sectors,
    List<Sync> feeds
  ) {}

  @GetMapping
  public Page list(
    @RequestParam(defaultValue = "") String q,
    @RequestParam(defaultValue = "") String kind,
    @RequestParam(defaultValue = "") String sector,
    @RequestParam(defaultValue = "") String code,
    @RequestParam(required = false) LocalDate start,
    @RequestParam(required = false) LocalDate end,
    @RequestParam(defaultValue = "1") int page
  ) {
    if (
      q.length() > 100 ||
      sector.length() > 100 ||
      (!code.isEmpty() && !code.matches("[0-9]{6}")) ||
      !Set.of("", "财经", "行业", "政策").contains(kind) ||
      page < 1 ||
      page > 1000000 ||
      (start != null && end != null && start.isAfter(end))
    ) throw ApiException.invalid("请检查新闻查询条件");
    String sql = " FROM news_item n WHERE 1=1";
    List<Object> args = new ArrayList<>();
    if (!q.isBlank()) {
      sql +=
        " AND (LOCATE(?,n.title)>0 OR LOCATE(?,n.summary)>0 OR LOCATE(?,n.source_name)>0 OR EXISTS (SELECT 1 FROM news_link l JOIN market_stock s ON s.code=l.tag WHERE l.item_id=n.id AND (s.code=? OR LOCATE(?,s.stock_name)>0)))";
      args.addAll(Collections.nCopies(5, q.trim()));
    }
    if (!kind.isEmpty()) {
      sql += " AND n.kind=?";
      args.add(kind);
    }
    if (!sector.isEmpty()) {
      sql +=
        " AND EXISTS (SELECT 1 FROM news_link l WHERE l.item_id=n.id AND l.tag=?)";
      args.add(sector);
    }
    if (!code.isEmpty()) {
      sql +=
        " AND EXISTS (SELECT 1 FROM news_link l WHERE l.item_id=n.id AND (l.tag=? OR l.tag=(SELECT sector FROM company_profile WHERE code=?)))";
      args.add(code);
      args.add(code);
    }
    if (start != null) {
      sql += " AND n.published>=?";
      args.add(start);
    }
    if (end != null) {
      sql += " AND n.published<?";
      args.add(end.plusDays(1));
    }
    int total = db.queryForObject(
      "SELECT COUNT(*)" + sql,
      Integer.class,
      args.toArray()
    );
    args.add((page - 1) * 20);
    var articles = db.query(
      "SELECT n.*" + sql + " ORDER BY n.published DESC,n.id LIMIT 20 OFFSET ?",
      (r, i) ->
        new Article(
          r.getString("id"),
          r.getString("title"),
          r.getString("summary"),
          r.getString("source_name"),
          r.getString("source_url"),
          r.getString("kind"),
          r.getTimestamp("published").toLocalDateTime().toString(),
          new ArrayList<>(),
          new ArrayList<>()
        ),
      args.toArray()
    );
    if (!articles.isEmpty()) {
      Map<String, Article> index = new HashMap<>();
      articles.forEach(a -> index.put(a.id(), a));
      db.query(
        "SELECT l.item_id,l.tag,s.stock_name FROM news_link l LEFT JOIN market_stock s ON s.code=l.tag WHERE l.item_id IN (" +
        String.join(",", Collections.nCopies(index.size(), "?")) +
        ") ORDER BY l.tag",
        r -> {
          Article item = index.get(r.getString(1));
          if (r.getString(3) == null) item.sectors().add(r.getString(2));
          else item.companies().add(r.getString(2) + " " + r.getString(3));
        },
        index.keySet().toArray()
      );
    }
    return new Page(
      articles,
      total,
      db.queryForList(
        "SELECT DISTINCT sector FROM company_profile ORDER BY sector",
        String.class
      ),
      db.query("SELECT * FROM news_sync ORDER BY channel", (r, i) ->
        new Sync(
          r.getString("channel"),
          r.getString("state"),
          r.getString("checked_at"),
          r.getInt("added")
        )
      )
    );
  }
}
