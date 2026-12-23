package cn.analyst.market;

import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface FinanceMapper {
  record Summary(
    String code,
    String name,
    String period,
    String orgType,
    String currency,
    String notice,
    String revised,
    String metrics
  ) {}
  record Raw(String balance, String income, String cash, String synced) {}

  @Select(
    """
    SELECT f.code,s.stock_name,f.report_date,f.org_type,f.currency,f.notice_date,f.revised_date,f.metrics
    FROM financial_report f JOIN market_stock s ON s.code=f.code
    WHERE f.code=#{code} ORDER BY f.report_date DESC
    """
  )
  List<Summary> history(@Param("code") String code);

  @Select(
    """
    SELECT balance_sheet,income_statement,cash_flow,synced_at FROM financial_report
    WHERE code=#{code} AND report_date=#{period}
    """
  )
  Raw statements(@Param("code") String code, @Param("period") String period);

  @Select(
    """
    SELECT f.code,s.stock_name,f.report_date,f.org_type,f.currency,f.notice_date,f.revised_date,f.metrics
    FROM financial_report f JOIN market_stock s ON s.code=f.code
    JOIN company_profile p ON p.code=f.code
    JOIN company_profile target ON target.code=#{code} AND target.segment=p.segment
    JOIN financial_report base ON base.code=target.code AND base.report_date=f.report_date
    AND base.org_type=f.org_type AND base.currency=f.currency
    WHERE f.report_date=#{period} AND s.active=TRUE AND f.code<>#{code}
    ORDER BY f.code
    """
  )
  List<Summary> peers(
    @Param("code") String code,
    @Param("period") String period
  );

  @Select(
    """
    SELECT state,started_at,finished_at,total_count,processed_count,changed_count,failed_count
    FROM finance_sync ORDER BY started_at DESC LIMIT 1
    """
  )
  CompanyMapper.Sync latest();
}
