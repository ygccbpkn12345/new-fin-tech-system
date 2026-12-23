import pytest
from services.company_feed import FIELDS
from services.company_sync import changes

SYMBOL = "920000.BJ"


def fixture():
    row = dict.fromkeys(FIELDS.values(), None)
    row.update(
        SECUCODE=SYMBOL,
        ORG_NAME="公司",
        MAIN_BUSINESS="主业",
        BOARD_NAME_1LEVEL="一级",
        BOARD_NAME_2LEVEL="二级",
        BOARD_NAME_3LEVEL="三级",
        LISTING_DATE="2020-12-23 00:00:00",
    )
    return row


def test_only_new_or_changed_data_is_published():
    row = fixture()
    updates, errors = changes([SYMBOL], [row], {})
    assert not errors and updates[0][0] == "920000" and updates[0][7] == "2020-12-23"
    previous = {SYMBOL: updates[0][-2]}
    assert changes([SYMBOL], [row], previous) == ([], [])
    row["MAIN_BUSINESS"] = "主业变更"
    assert changes([SYMBOL], [row], previous)[0][0][2] == "主业变更"


def test_missing_rows_and_required_fields_preserve_previous_profile():
    for rows in [
        [],
        [dict(fixture(), MAIN_BUSINESS="--")],
        [dict(fixture(), LISTING_DATE="invalid")],
    ]:
        assert changes([SYMBOL], rows, {SYMBOL: "prior"}) == ([], [SYMBOL])


def test_duplicate_and_wrong_exchange_rejected():
    for rows in [[fixture(), fixture()], [dict(fixture(), SECUCODE="920000.SH")]]:
        with pytest.raises(ValueError):
            changes([SYMBOL], rows, {})
