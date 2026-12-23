package cn.analyst.market;

import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface CompanyMapper {
  record Profile(
    String code,
    String ticker,
    String exchange,
    String name,
    String business,
    String sector,
    String industry,
    String segment,
    String csrc,
    String listed,
    String founded,
    String province,
    String details,
    String updatedAt
  ) {}
  record Peer(String code, String name) {}
  record Sync(
    String state,
    String startedAt,
    String finishedAt,
    int total,
    int processed,
    int changed,
    int failed
  ) {}

  @Select(
    """
    SELECT p.code,s.stock_name,s.exchange_code,p.company_name,p.main_business,p.sector,p.industry,p.segment,
    p.csrc,p.listed,p.founded,p.province,p.details,p.updated_at
    FROM company_profile p JOIN market_stock s ON s.code=p.code WHERE p.code=#{code} AND s.active=TRUE
    """
  )
  Profile find(@Param("code") String code);

  @Select(
    """
    SELECT p.code,s.stock_name FROM company_profile p JOIN market_stock s ON s.code=p.code
    WHERE p.segment=#{segment} AND p.code<>#{code} AND s.active=TRUE ORDER BY p.code LIMIT 6
    """
  )
  List<Peer> peers(
    @Param("segment") String segment,
    @Param("code") String code
  );

  @Select(
    """
    SELECT state,started_at,finished_at,total_count,processed_count,changed_count,failed_count
    FROM company_sync ORDER BY started_at DESC LIMIT 1
    """
  )
  Sync latest();
}
