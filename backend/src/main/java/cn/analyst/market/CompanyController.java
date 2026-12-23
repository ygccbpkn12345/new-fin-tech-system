package cn.analyst.market;

import cn.analyst.common.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/companies")
public class CompanyController {

  private final CompanyMapper mapper;

  public CompanyController(CompanyMapper mapper) {
    this.mapper = mapper;
  }

  @GetMapping("/sync")
  public CompanyMapper.Sync sync() {
    return mapper.latest();
  }

  public record Detail(
    JsonNode profile,
    List<CompanyMapper.Peer> peers,
    CompanyMapper.Sync sync
  ) {}

  @GetMapping("/{code}")
  public Detail company(@PathVariable String code) throws java.io.IOException {
    Input.code(code);
    var p = mapper.find(code);
    if (p == null) throw new ApiException(
      404,
      "COMPANY_NOT_FOUND",
      "暂无该公司的档案，请检查代码或等待资料同步"
    );
    var profile = Json.M.valueToTree(p);
    ((com.fasterxml.jackson.databind.node.ObjectNode) profile).set(
        "details",
        Json.M.readTree(p.details())
      );
    return new Detail(
      profile,
      mapper.peers(p.segment(), code),
      mapper.latest()
    );
  }
}
