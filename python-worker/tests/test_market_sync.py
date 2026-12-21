import unittest
from unittest.mock import Mock
from datetime import date, datetime
from services import market_sync as sync

STOCK = dict(symbol="sz000063", code="000063", name="中兴通讯", trade=1, volume=10)
FIRST = date(2026, 12, 18)
LAST = date(2026, 12, 21)


def candle(day):
    return dict(day=str(day), open="10", close="11", low="9", high="12", volume="1200")


class MarketTests(unittest.TestCase):
    def test_search_fields(self):
        self.assertEqual(
            sync.names(STOCK, {"000063": "zxtx"}),
            ("000063", "SZ", "中兴通讯", "ZHONGXINGTONGXUN", "ZXTX"),
        )

    def test_close_cutoff(self):
        self.assertLess(sync.session_cutoff(datetime(2026, 12, 21, 16, 59, tzinfo=sync.CST)), LAST)
        self.assertEqual(len(sync.parse_bars([candle(FIRST), candle(LAST)], FIRST)), 1)

    def test_increment_keeps_overlap(self):
        feed = Mock()
        feed.history.return_value = [candle(date(2026, 12, 17)), candle(FIRST), candle(LAST)]
        _, rows, error = sync.collect(feed, STOCK, FIRST, LAST)
        self.assertIsNone(error)
        self.assertEqual([bar[0] for bar in rows], [FIRST, LAST])
        feed.history.assert_called_once_with("sz000063", 7)

    def test_gap_and_invalid_prices(self):
        feed = Mock()
        for history in [[candle(LAST)], [candle(FIRST)], [dict(candle(FIRST), low="20")], []]:
            feed.history.return_value = history
            _, rows, error = sync.collect(feed, STOCK, FIRST, LAST)
            self.assertEqual(rows, [])
            self.assertTrue(error)

    def test_suspension(self):
        feed = Mock()
        feed.history.return_value = [candle(FIRST)]
        _, rows, error = sync.collect(feed, dict(STOCK, volume=0), FIRST, LAST)
        self.assertIsNone(error)
        self.assertEqual([row[0] for row in rows], [FIRST])
