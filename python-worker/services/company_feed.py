"""Batch queries to Eastmoney company profiles, keyed by exchange-qualified A-share code."""

import time
import requests

URL = "https://datacenter-web.eastmoney.com/api/data/v1/get"
FIELDS = {
    "name": "ORG_NAME",
    "englishName": "ORG_NAME_EN",
    "board": "TRADE_MARKET",
    "province": "PROVINCE",
    "founded": "FOUND_DATE",
    "listed": "LISTING_DATE",
    "chairman": "CHAIRMAN",
    "legalPerson": "LEGAL_PERSON",
    "controller": "REAL_CONTROLER",
    "holder": "CONTROL_HOLDER",
    "employees": "TOTAL_NUM",
    "website": "ORG_WEB",
    "address": "REG_ADDRESS",
    "phone": "ORG_TEL",
    "email": "ORG_EMAIL",
    "overview": "ORG_PROFIE",
    "business": "MAIN_BUSINESS",
    "scope": "BUSINESS_SCOPE",
    "sector": "BOARD_NAME_1LEVEL",
    "industry": "BOARD_NAME_2LEVEL",
    "segment": "BOARD_NAME_3LEVEL",
    "csrc": "CSRC_INDUSTRY_NAME",
    "registration": "REG_NUM",
    "capital": "REG_CAPITAL",
    "currency": "CURRENCY",
}


def fetch(symbols):
    params = dict(
        reportName="RPT_F10_ORG_BASICINFO",
        columns="SECUCODE," + ",".join(FIELDS.values()),
        pageSize=len(symbols),
        filter="(SECUCODE in (" + ",".join(f'"{s}"' for s in symbols) + "))",
    )
    for attempt in range(3):
        try:
            response = requests.get(URL, params=params, timeout=(5, 20))
            response.raise_for_status()
            data = response.json()["result"]["data"]
            if not isinstance(data, list):
                raise ValueError("invalid profile response")
            return data
        except (requests.RequestException, ValueError, TypeError, KeyError):
            if attempt == 2:
                raise
            time.sleep(2**attempt)
