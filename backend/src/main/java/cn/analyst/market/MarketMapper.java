package cn.analyst.market;

import java.math.BigDecimal;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
public interface MarketMapper {
  record Stock(
    String code,
    String exchange,
    String name,
    String latest,
    BigDecimal closePrice,
    String previous,
    BigDecimal previousClose,
    String syncedAt,
    String error
  ) {}
  record Bar(
    String date,
    BigDecimal open,
    BigDecimal high,
    BigDecimal low,
    BigDecimal close,
    long volume
  ) {}
  record Sync(
    String state,
    String startedAt,
    String finishedAt,
    int total,
    int processed,
    int failures,
    int writtenRows,
    String latestDay
  ) {}

  String FILTER =
    """
    WHERE s.active=TRUE AND (#{keyword}='' OR s.code LIKE CONCAT(#{keyword},'%')
      OR s.stock_name LIKE CONCAT('%',#{keyword},'%')
      OR s.pinyin LIKE CONCAT(#{keyword},'%') OR s.initials LIKE CONCAT(#{keyword},'%'))
    """;

  @Select("SELECT COUNT(*) FROM market_stock s " + FILTER)
  int count(@Param("keyword") String keyword);

  @Select(
    """
    SELECT s.code,s.exchange_code,s.stock_name,s.latest_day,d.close_price,
           s.previous_day,p.close_price AS previous_close,s.synced_at,s.sync_error
    FROM market_stock s
    LEFT JOIN market_daily d ON d.code=s.code AND d.trade_day=s.latest_day
    LEFT JOIN market_daily p ON p.code=s.code AND p.trade_day=s.previous_day
    """ +
    FILTER +
    """
    ORDER BY CASE WHEN s.code=#{keyword} OR s.stock_name=#{keyword}
        OR s.initials=#{keyword} OR s.pinyin=#{keyword} THEN 0 ELSE 1 END,s.code
    LIMIT #{size} OFFSET #{offset}
    """
  )
  List<Stock> stocks(
    @Param("keyword") String keyword,
    @Param("size") int size,
    @Param("offset") long offset
  );

  @Select(
    """
    SELECT trade_day,open_price,high_price,low_price,close_price,volume
    FROM market_daily WHERE code=#{code} ORDER BY trade_day DESC LIMIT #{size} OFFSET #{offset}
    """
  )
  List<Bar> bars(
    @Param("code") String code,
    @Param("size") int size,
    @Param("offset") long offset
  );

  @Select("SELECT COUNT(*) FROM market_daily WHERE code=#{code}")
  int barCount(@Param("code") String code);

  @Select(
    "SELECT s.stock_name FROM market_stock s JOIN market_daily d ON s.code=d.code WHERE s.code=#{code} AND d.trade_day=#{day}"
  )
  String analysisName(@Param("code") String code, @Param("day") String day);

  @Select(
    """
    SELECT state,started_at,finished_at,total_count,processed_count,failed_count,written_rows,latest_day
    FROM market_sync ORDER BY started_at DESC LIMIT 1
    """
  )
  Sync latest();
}
