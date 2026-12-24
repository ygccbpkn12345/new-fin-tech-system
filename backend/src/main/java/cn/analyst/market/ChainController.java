package cn.analyst.market;

import cn.analyst.common.ApiException;
import cn.analyst.common.Input;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/chain")
public class ChainController {

  private final JdbcTemplate db;

  public ChainController(JdbcTemplate db) {
    this.db = db;
  }

  record Choice(String code, String name, String segment, int links) {}

  record Edge(
    String direction,
    String name,
    String code,
    String segment,
    int year,
    String issuer,
    String reporter,
    String side,
    int position,
    Double share,
    String published,
    String url,
    String noticeId
  ) {}

  record Disclosure(
    int year,
    String published,
    String state,
    int anonymous,
    String url
  ) {}

  record Detail(
    Choice company,
    List<Edge> edges,
    List<Disclosure> reports,
    List<Integer> years
  ) {}

  record Stats(
    int reports,
    int relations,
    int issuers,
    String lastRun,
    String state
  ) {}

  record Search(List<Choice> items, Stats stats) {}

  private static final String STOCK =
    " SELECT s.code,s.stock_name,p.segment,(SELECT COUNT(*) FROM chain_edge e WHERE e.issuer=s.code)+(SELECT COUNT(*) FROM chain_edge e WHERE e.partner_code=s.code) AS links FROM market_stock s LEFT JOIN company_profile p ON s.code=p.code WHERE s.active=TRUE ";

  private List<Choice> choices(String sql, Object... args) {
    return db.query(
      STOCK + sql,
      (r, i) ->
        new Choice(r.getString(1), r.getString(2), r.getString(3), r.getInt(4)),
      args
    );
  }

  @GetMapping
  public Search search(@RequestParam(defaultValue = "") String q) {
    q = q.trim();
    if (q.length() > 100) throw ApiException.invalid("查询条件太长");
    List<Choice> rows = q.isEmpty()
      ? choices(" ORDER BY links DESC,s.code LIMIT 16")
      : choices(
        """
        AND (LOCATE(?,s.stock_name)>0 OR LOCATE(?,s.code)>0 OR LOCATE(?,s.initials)>0 OR LOCATE(?,s.pinyin)>0 OR LOCATE(?,p.company_name)>0 OR LOCATE(?,p.segment)>0
        OR EXISTS (SELECT 1 FROM chain_edge t WHERE t.issuer=s.code AND LOCATE(?,t.partner)>0))
        ORDER BY CASE WHEN s.code=? OR s.stock_name=? THEN 0 ELSE 1 END, links DESC,s.code LIMIT 30
        """,
        q,
        q,
        q.toUpperCase(Locale.ROOT),
        q.toUpperCase(Locale.ROOT),
        q,
        q,
        q,
        q,
        q
      );
    var stats = db.queryForObject(
      """
      SELECT (SELECT COUNT(*) FROM chain_report WHERE state<>'FAILED'),(SELECT COUNT(*) FROM chain_edge),(SELECT COUNT(DISTINCT issuer) FROM chain_edge),
      (SELECT MAX(finished_at) FROM chain_sync),(SELECT state FROM chain_sync ORDER BY started_at DESC LIMIT 1)
      """,
      (r, i) ->
        new Stats(
          r.getInt(1),
          r.getInt(2),
          r.getInt(3),
          r.getString(4),
          r.getString(5)
        )
    );
    return new Search(rows, stats);
  }

  @GetMapping("/{code}")
  public Detail detail(@PathVariable String code) {
    Input.code(code);
    var items = choices(" AND s.code=?", code);
    if (items.isEmpty()) throw new ApiException(
      404,
      "NOT_FOUND",
      "未找到上市公司"
    );
    var edges = db.query(
      """
      SELECT e.*,r.published,r.source_url,r.notice_id,s.stock_name,p.segment
      FROM chain_edge e JOIN chain_report r ON r.issuer=e.issuer AND r.fiscal_year=e.fiscal_year
      JOIN market_stock s ON s.code=e.issuer
      LEFT JOIN company_profile p ON p.code=CASE WHEN e.issuer=? THEN e.partner_code ELSE e.issuer END
      WHERE e.issuer=? OR e.partner_code=?
      ORDER BY e.fiscal_year DESC,e.issuer,e.side,e.position_no
      """,
      (r, i) -> {
        boolean own = code.equals(r.getString("issuer"));
        boolean supplier = "supplier".equals(r.getString("side"));
        var pct = r.getBigDecimal("share_pct");
        return new Edge(
          own == supplier ? "up" : "down",
          own ? r.getString("partner") : r.getString("stock_name"),
          own ? r.getString("partner_code") : r.getString("issuer"),
          r.getString("segment"),
          r.getInt("fiscal_year"),
          r.getString("issuer"),
          r.getString("stock_name"),
          r.getString("side"),
          r.getInt("position_no"),
          pct == null ? null : pct.doubleValue(),
          r.getString("published"),
          r.getString("source_url"),
          r.getString("notice_id")
        );
      },
      code,
      code,
      code
    );
    var reports = db.query(
      "SELECT * FROM chain_report WHERE issuer=? ORDER BY fiscal_year DESC",
      (r, i) ->
        new Disclosure(
          r.getInt("fiscal_year"),
          r.getString("published"),
          r.getString("state"),
          r.getInt("anonymous_count"),
          r.getString("source_url")
        ),
      code
    );
    Set<Integer> years = new TreeSet<>(Comparator.reverseOrder());
    edges.forEach(e -> years.add(e.year()));
    reports.forEach(r -> years.add(r.year()));
    return new Detail(items.get(0), edges, reports, List.copyOf(years));
  }
}
