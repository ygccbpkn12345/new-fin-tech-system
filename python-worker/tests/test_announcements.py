from datetime import date
import pytest
from services import announcement_sync as feed

DAY = date(2026, 12, 23)


def test_disclosure_mapping_and_path():
    row = dict(
        secCode="000001",
        announcementId="1225739674",
        announcementTitle="<em>重大</em>资产重组",
        announcementTime=1797942882000,
        adjunctUrl="finalpage/2026-12-22/1225739674.PDF",
    )
    record = feed.normalize(row)
    assert record[2:6] == ("重大资产重组", date(2026, 12, 22), "并购重组", True)
    assert record[-1] == row["adjunctUrl"]
    row.update(announcementTitle="2026年第三季度报告", adjunctUrl="http://other.example/file.pdf")
    record = feed.normalize(row)
    assert record[4:6] == ("定期报告", False) and record[-1] is None


def test_labels_recognize_english_annual_reports():
    row = dict(
        secCode="000001",
        announcementId="1225739674",
        announcementTitle="Annual Report",
        announcementTime=1797942882000,
        announcementType="01010503||010112||010301",
    )
    assert feed.normalize(row)[4] == "定期报告"


def test_repeated_page_never_accepted():
    def fetch(*args):
        return dict(
            totalAnnouncement=60,
            announcements=[dict(secCode="600519", announcementId=str(i)) for i in range(30)],
        )

    with pytest.raises(ValueError, match="Unstable"):
        list(feed.pages(DAY, DAY, loader=fetch))


def test_split_and_peak_day(monkeypatch):
    def fetch(a, b, *args):
        return dict(totalAnnouncement=3100 if b == DAY else 0, announcements=[])

    monkeypatch.setattr(feed, "grouped", lambda a, b, k, active: [[a, b, active]])
    assert list(feed.pages(date(2026, 12, 22), DAY, loader=fetch, active={"000001"})) == [
        [DAY, DAY, {"000001"}]
    ]


def test_last_success_overlap_and_downtime():
    windows = list(feed.windows(DAY, date(2026, 12, 1)))
    assert windows[0][0] == date(2026, 11, 29)
    assert windows[-1][1] == DAY
    assert all((b - a).days <= 6 and not k for a, b, k in windows)
    assert len(list(feed.windows(DAY, None))) == 5
