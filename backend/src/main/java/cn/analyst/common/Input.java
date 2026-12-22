package cn.analyst.common;

import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;

public final class Input {

  private Input() {}

  public static void fields(JsonNode n, String... names) {
    if (n == null || !n.isObject()) throw ApiException.invalid(
      "请求体必须为JSON对象"
    );
    Set<String> allowed = Set.of(names);
    n
      .fieldNames()
      .forEachRemaining(k -> {
        if (!allowed.contains(k)) throw ApiException.invalid(
          "不支持的字段：" + k
        );
      });
  }

  public static String required(JsonNode n, String key, int max) {
    JsonNode v = n.get(key);
    if (
      v == null ||
      !v.isTextual() ||
      v.asText().trim().isEmpty() ||
      v.asText().length() > max
    ) throw ApiException.invalid(key + "不能为空且长度不能超过" + max);
    return v.asText().trim();
  }

  public static String code(String s) {
    if (s == null || !s.matches("[0-9]{6}")) throw ApiException.invalid(
      "股票代码必须为六位数字字符串"
    );
    return s;
  }

  public static String uuid(String s) {
    try {
      if (
        !java.util.UUID.fromString(s).toString().equalsIgnoreCase(s)
      ) throw new IllegalArgumentException();
      return s;
    } catch (Exception e) {
      throw new ApiException(400, "INVALID_REQUEST", "资源ID格式错误");
    }
  }

  public static String date(String s) {
    try {
      if (
        !s.matches("\\d{4}-\\d{2}-\\d{2}")
      ) throw new IllegalArgumentException();
      return LocalDate.parse(s).toString();
    } catch (Exception e) {
      throw ApiException.invalid("日期必须是有效的YYYY-MM-DD");
    }
  }

  public static String source(String s, boolean local) {
    if (
      !(local
          ? Set.of("mysql", "local_file", "baostock", "tushare")
          : Set.of("baostock", "tushare")).contains(s)
    ) throw ApiException.invalid("不支持的数据源");
    return s;
  }

  public static String key(String key) {
    if (
      key == null || key.isBlank() || key.length() > 64
    ) throw new ApiException(400, "INVALID_REQUEST", "缺少有效Idempotency-Key");
    return key;
  }

  public static int page(int p, int s) {
    if (p < 1 || s < 1 || s > 100) throw ApiException.invalid(
      "page>=1且size范围为1~100"
    );
    return p;
  }

  public static void range(String from, String to) {
    if (from != null) date(from);
    if (to != null) date(to);
    if (
      from != null && to != null && from.compareTo(to) > 0
    ) throw ApiException.invalid("开始日期不能晚于结束日期");
  }
}
