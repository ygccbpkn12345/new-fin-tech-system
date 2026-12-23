package cn.analyst.market;

import cn.analyst.common.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.time.LocalDate;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/financials")
public class FinanceController {

  private final FinanceMapper mapper;
  private final CompanyMapper companies;

  public FinanceController(FinanceMapper mapper, CompanyMapper companies) {
    this.mapper = mapper;
    this.companies = companies;
  }

  public record Overview(
    String segment,
    List<JsonNode> history,
    CompanyMapper.Sync sync
  ) {}

  private List<JsonNode> parse(List<FinanceMapper.Summary> items)
    throws IOException {
    List<JsonNode> data = new ArrayList<>();
    for (var row : items) {
      ObjectNode node = Json.M.valueToTree(row);
      node.set("metrics", Json.M.readTree(row.metrics()));
      data.add(node);
    }
    return data;
  }

  @GetMapping("/sync")
  public CompanyMapper.Sync sync() {
    return mapper.latest();
  }

  @GetMapping("/{code}")
  public Overview overview(@PathVariable String code) throws IOException {
    Input.code(code);
    var company = companies.find(code);
    if (company == null) throw new ApiException(
      404,
      "COMPANY_NOT_FOUND",
      "公司档案尚未收录"
    );
    return new Overview(
      company.segment(),
      parse(mapper.history(code)),
      mapper.latest()
    );
  }

  @GetMapping("/{code}/{period}")
  public Object report(@PathVariable String code, @PathVariable String period)
    throws IOException {
    Input.code(code);
    try {
      LocalDate.parse(period);
    } catch (java.time.DateTimeException e) {
      throw ApiException.invalid("报告期应为有效日期");
    }
    var raw = mapper.statements(code, period);
    if (raw == null) throw new ApiException(
      404,
      "REPORT_NOT_FOUND",
      "暂无该期财报"
    );
    return Json.obj(
      "balance",
      Json.M.readTree(raw.balance()),
      "income",
      Json.M.readTree(raw.income()),
      "cash",
      Json.M.readTree(raw.cash()),
      "synced",
      raw.synced(),
      "peers",
      parse(mapper.peers(code, period))
    );
  }
}
