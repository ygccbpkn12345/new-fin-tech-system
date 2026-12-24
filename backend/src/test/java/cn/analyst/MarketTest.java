package cn.analyst;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
  properties = {
    "spring.datasource.url=jdbc:h2:mem:market;MODE=MySQL;DB_CLOSE_DELAY=-1",
  }
)
@AutoConfigureMockMvc
@ActiveProfiles("h2")
class MarketTest {

  @Autowired
  MockMvc mvc;

  @Autowired
  JdbcTemplate db;

  @Autowired
  cn.analyst.market.MarketMapper market;

  @Test
  void readsSyncedQuotesAndAllSearchFormsWithoutWorker() throws Exception {
    db.update(
      "INSERT INTO market_stock(code,exchange_code,stock_name,pinyin,initials,active,latest_day,previous_day) VALUES ('000063','SZ','中兴通讯','ZHONGXINGTONGXUN','ZXTX',TRUE,'2026-01-09','2026-01-08'),('000064','SZ','已退市','YITUISHI','YTS',FALSE,NULL,NULL)"
    );
    db.update(
      "INSERT INTO market_daily VALUES ('000063','2026-01-09',11,12,10,12,111),('000063','2026-01-08',10,11,9,10,222)"
    );
    db.update(
      "INSERT INTO market_sync VALUES ('test','2026-01-09','2026-01-09','COMPLETED',1,1,0,2,'2026-01-09')"
    );
    org.junit.jupiter.api.Assertions.assertEquals(
      "中兴通讯",
      market.analysisName("000063", "2026-01-09")
    );
    org.junit.jupiter.api.Assertions.assertNull(
      market.analysisName("000063", "2026-01-10")
    );
    db.update(
      "INSERT INTO company_profile(code,company_name,main_business,sector,industry,segment,details,content_hash,updated_at) VALUES ('000063','中兴通讯股份有限公司','通信设备','通信','设备','网络',?,'hash','2026-01-09')",
      "{\"board\":\"主板\"}"
    );
    mvc
      .perform(get("/api/v1/companies/000063"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.profile.business").value("通信设备"))
      .andExpect(jsonPath("$.data.profile.details.board").value("主板"))
      .andExpect(jsonPath("$.data.peers").isEmpty());
    mvc
      .perform(get("/api/v1/companies/000064"))
      .andExpect(status().isNotFound());
    mvc
      .perform(get("/api/v1/companies/abc"))
      .andExpect(status().isUnprocessableEntity());
    db.update(
      "INSERT INTO financial_report VALUES ('000063','2025-12-31','通用','CNY','2026-03-01','2026-03-02',?,'{}','{}',?,'hash','2026-03-03')",
      "{\"TOTAL_ASSETS\":120}",
      "{\"assets\":120}"
    );
    mvc
      .perform(get("/api/v1/financials/000063"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.history[0].metrics.assets").value(120));
    mvc
      .perform(get("/api/v1/financials/000063/2025-12-31"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.balance.TOTAL_ASSETS").value(120))
      .andExpect(jsonPath("$.data.peers").isEmpty());
    mvc
      .perform(get("/api/v1/financials/000063/2025-02-30"))
      .andExpect(status().isUnprocessableEntity());
    mvc
      .perform(get("/api/v1/financials/000063/2025-03-31"))
      .andExpect(status().isNotFound());
    for (String q : new String[] {
      "",
      "000063",
      "0000",
      "中兴",
      "通讯",
      "zxtx",
      "ZhongXingTongXun",
    }) {
      mvc
        .perform(get("/api/v1/market/stocks").param("keyword", q))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.total").value(1))
        .andExpect(jsonPath("$.data.items[0].stockName").value("中兴通讯"))
        .andExpect(jsonPath("$.data.items[0].recentQuotes[1].close").value(12))
        .andExpect(jsonPath("$.data.sync.latestDay").value("2026-01-09"));
    }
    mvc
      .perform(get("/api/v1/market/stocks/000063/bars?size=1&page=2"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.items[0].date").value("2026-01-08"))
      .andExpect(jsonPath("$.data.total").value(2));
    mvc
      .perform(get("/api/v1/market/stocks/000063/bars?size=501"))
      .andExpect(status().isUnprocessableEntity());
    mvc
      .perform(get("/api/v1/market/stocks?keyword=_"))
      .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void announcementSearchAndOriginal() throws Exception {
    db.update(
      "INSERT INTO market_stock(code,exchange_code,stock_name,pinyin,initials,active) VALUES ('600519','SH','贵州茅台','GUIZHOUMAOTAI','GZMT',TRUE)"
    );
    db.update(
      "INSERT INTO announcement VALUES ('600519','123456','重大合同公告','2026-01-01','经营事项',TRUE,'test','finalpage/2026-01-01/123456.PDF')"
    );
    byte[] pdf = "%PDF-1.4 test %%EOF".getBytes();
    db.update(
      "INSERT INTO announcement_pdf VALUES ('finalpage/2026-01-01/123456.PDF',?)",
      pdf
    );
    String path = "/api/v1/announcements";
    mvc
      .perform(
        get(path)
          .param("q", "gzmt")
          .param("major", "true")
          .param("category", "经营事项")
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.items[0].id").value("123456"));
    mvc
      .perform(get(path).param("start", "2026-01-02"))
      .andExpect(jsonPath("$.data.total").value(0));
    mvc
      .perform(get(path).param("page", "0"))
      .andExpect(status().isUnprocessableEntity());
    mvc
      .perform(get(path + "/123456/pdf"))
      .andExpect(content().contentType("application/pdf"))
      .andExpect(content().bytes(pdf));
    mvc.perform(get(path + "/123457/pdf")).andExpect(status().isNotFound());
  }

  @Test
  void newsFiltersAndRelations() throws Exception {
    db.update(
      "INSERT INTO news_item VALUES (REPEAT('a',64),REPEAT('b',64),'行业新规','摘要','中国政府网','https://www.gov.cn/','政策','2026-03-10 12:10:00')"
    );
    db.update("INSERT INTO news_link VALUES (REPEAT('a',64),'银行')");
    mvc
      .perform(
        get("/api/v1/news")
          .param("q", "新规")
          .param("kind", "政策")
          .param("end", "2026-03-10")
          .param("sector", "银行")
      )
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.items[0].sectors[0]").value("银行"));
    mvc
      .perform(get("/api/v1/news").param("kind", "行业"))
      .andExpect(jsonPath("$.data.total").value(0));
    mvc
      .perform(get("/api/v1/news").param("code", "bad"))
      .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void chainReversesDirectionAndPreservesReporter() throws Exception {
    db.update(
      "INSERT INTO market_stock(code,exchange_code,stock_name,pinyin,initials,active) VALUES ('300393','SZ','甲','JIA','J',TRUE),('300750','SZ','乙','YI','Y',TRUE)"
    );
    db.update(
      "INSERT INTO chain_report VALUES ('300393',2025,'123456','2026-03-01','https://money.finance.sina.com.cn/',CURRENT_TIMESTAMP,'READY',0)"
    );
    db.update(
      "INSERT INTO chain_edge VALUES ('300393',2025,'customer',1,'乙','300750',15.23)"
    );
    mvc
      .perform(get("/api/v1/chain").param("q", "乙"))
      .andExpect(status().isOk())
      .andExpect(jsonPath("$.data.stats.relations").value(1));
    mvc
      .perform(get("/api/v1/chain/300393"))
      .andExpect(jsonPath("$.data.edges[0].direction").value("down"));
    mvc
      .perform(get("/api/v1/chain/300750"))
      .andExpect(jsonPath("$.data.edges[0].direction").value("up"))
      .andExpect(jsonPath("$.data.edges[0].reporter").value("甲"))
      .andExpect(jsonPath("$.data.edges[0].share").value(15.23));
  }
}
