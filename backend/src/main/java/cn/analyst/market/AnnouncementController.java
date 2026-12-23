package cn.analyst.market;

import cn.analyst.common.ApiException;
import java.io.IOException;
import java.net.URI;
import java.time.LocalDate;
import java.util.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/announcements")
public class AnnouncementController {

  private final JdbcTemplate db;
  private static final int LIMIT = 32 * 1024 * 1024;

  public AnnouncementController(JdbcTemplate db) {
    this.db = db;
  }

  record Notice(
    String code,
    String name,
    String id,
    String title,
    String day,
    String category,
    boolean major,
    String pdf
  ) {}

  record Result(List<Notice> items, int total, String state, String updated) {}

  @GetMapping
  public Result list(
    @RequestParam(defaultValue = "") String q,
    @RequestParam(defaultValue = "") String category,
    @RequestParam(defaultValue = "false") boolean major,
    @RequestParam(required = false) LocalDate start,
    @RequestParam(required = false) LocalDate end,
    @RequestParam(defaultValue = "1") int page
  ) {
    if (
      q.length() > 100 ||
      category.length() > 32 ||
      page < 1 ||
      page > 1000000 ||
      (start != null && end != null && start.isAfter(end))
    ) throw ApiException.invalid("请检查查询条件或日期范围");
    String sql =
      " FROM announcement a JOIN market_stock s ON s.code=a.code WHERE s.active=TRUE";
    List<Object> args = new ArrayList<>();
    if (!q.isBlank()) {
      sql +=
        " AND (LOCATE(?,a.title)>0 OR LOCATE(?,s.stock_name)>0 OR LOCATE(?,a.code)>0 OR LOCATE(?,s.initials)>0 OR LOCATE(?,s.pinyin)>0)";
      args.addAll(Collections.nCopies(3, q.trim()));
      args.addAll(Collections.nCopies(2, q.trim().toUpperCase(Locale.ROOT)));
    }
    if (!category.isBlank()) {
      sql += " AND a.category=?";
      args.add(category);
    }
    if (major) sql += " AND a.major_event=TRUE";
    if (start != null) {
      sql += " AND a.published>=?";
      args.add(start);
    }
    if (end != null) {
      sql += " AND a.published<=?";
      args.add(end);
    }
    int total = db.queryForObject(
      "SELECT COUNT(*)" + sql,
      Integer.class,
      args.toArray()
    );
    args.add((page - 1) * 20);
    var rows = db.query(
      "SELECT a.code,s.stock_name,a.notice_id,a.title,a.published,a.category,a.major_event,a.pdf_path" +
      sql +
      " ORDER BY a.published DESC,a.notice_id DESC,a.code LIMIT 20 OFFSET ?",
      (rs, n) ->
        new Notice(
          rs.getString(1),
          rs.getString(2),
          rs.getString(3),
          rs.getString(4),
          rs.getString(5),
          rs.getString(6),
          rs.getBoolean(7),
          rs.getString(8)
        ),
      args.toArray()
    );
    var state = db.query(
      "SELECT state,finished_at FROM announcement_sync ORDER BY started_at DESC LIMIT 1",
      (rs, n) -> new Result(rows, total, rs.getString(1), rs.getString(2))
    );
    return state.isEmpty()
      ? new Result(rows, total, "WAITING", null)
      : state.get(0);
  }

  @GetMapping(value = "/{id}/pdf", produces = "application/pdf")
  public ResponseEntity<byte[]> pdf(@PathVariable String id) {
    var paths = db.queryForList(
      "SELECT pdf_path FROM announcement WHERE notice_id=? AND pdf_path IS NOT NULL LIMIT 1",
      String.class,
      id
    );
    if (
      paths.isEmpty() ||
      !paths.get(0).matches("finalpage/\\d{4}-\\d{2}-\\d{2}/\\d+\\.(?i:pdf)")
    ) throw new ApiException(404, "NOT_FOUND", "该公告暂无 PDF 原文");
    String path = paths.get(0);
    byte[] body = load(path);
    return ResponseEntity.ok()
      .contentType(MediaType.APPLICATION_PDF)
      .header("X-Content-Type-Options", "nosniff")
      .header("Content-Disposition", "inline; filename=\"" + id + ".pdf\"")
      .body(body);
  }

  private synchronized byte[] load(String path) {
    var cache = db.queryForList(
      "SELECT content FROM announcement_pdf WHERE pdf_path=?",
      byte[].class,
      path
    );
    if (!cache.isEmpty()) return cache.get(0);
    try {
      var connection = (java.net.HttpURLConnection) URI.create(
        "https://static.cninfo.com.cn/" + path
      )
        .toURL()
        .openConnection();
      connection.setInstanceFollowRedirects(false);
      connection.setConnectTimeout(6000);
      connection.setReadTimeout(20000);
      try (var stream = connection.getInputStream()) {
        if (
          connection.getResponseCode() != 200 ||
          connection.getContentLengthLong() > LIMIT
        ) throw new IOException();
        byte[] bytes = stream.readNBytes(LIMIT + 1);
        if (
          bytes.length > LIMIT ||
          bytes.length < 10 ||
          !new String(
            bytes,
            0,
            5,
            java.nio.charset.StandardCharsets.US_ASCII
          ).equals("%PDF-") ||
          !new String(
            bytes,
            Math.max(0, bytes.length - 1024),
            Math.min(1024, bytes.length),
            java.nio.charset.StandardCharsets.US_ASCII
          ).contains("%%EOF")
        ) throw new IOException();
        db.update(
          "INSERT INTO announcement_pdf(pdf_path,content) VALUES (?,?)",
          path,
          bytes
        );
        return bytes;
      } finally {
        connection.disconnect();
      }
    } catch (IOException e) {
      throw new ApiException(
        502,
        "PDF_UNAVAILABLE",
        "原文下载失败或超过 32 MB，请使用巨潮资讯原文链接"
      );
    }
  }
}
