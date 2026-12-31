#!/usr/bin/env python3
"""Статистика App Store (Sales & Trends) за всё время.

Режимы:
  python3 tools/asc_sales.py all     # полная сводка за всё время
  python3 tools/asc_sales.py probe   # проверить доступ на вчерашнем дневном отчёте

Нужны секреты ASC_KEY_ID, ASC_ISSUER_ID, ASC_KEY_P8, ASC_VENDOR_NUMBER.
Vendor Number: App Store Connect -> Payments and Financial Reports ->
под названием юрлица вверху слева (Vendor # ...).

Apple хранит дневные, недельные и месячные отчёты один год, годовые —
бессрочно. Поэтому старые годы берутся из YEARLY-отчётов, а последний год —
из DAILY, без двойного счёта. Отчёты сохраняются в .artifacts/asc-sales/.
"""
import csv
import gzip
import io
import os
import sys
import time
from collections import defaultdict
from datetime import date, datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation
from pathlib import Path

import jwt
import requests

BASE = "https://api.appstoreconnect.apple.com"
BUNDLE_ID = os.environ.get("BUNDLE_ID", "ru.palmdate.app")
OUT = Path(".artifacts/asc-sales")
FALLBACK_START = date(2008, 7, 10)


def make_key(text):
    body = "".join(
        text.replace("-----BEGIN PRIVATE KEY-----", "")
        .replace("-----END PRIVATE KEY-----", "")
        .split()
    )
    return "-----BEGIN PRIVATE KEY-----\n" + "\n".join(
        body[i : i + 64] for i in range(0, len(body), 64)
    ) + "\n-----END PRIVATE KEY-----\n"


class Client:
    def __init__(self):
        self.kid = os.environ.get("ASC_KEY_ID", "").strip()
        self.iss = os.environ.get("ASC_ISSUER_ID", "").strip()
        self.key = os.environ.get("ASC_KEY_P8", "")
        self.vendor = os.environ.get("ASC_VENDOR_NUMBER", "").strip() or "86640094"
        self._token = None
        self._token_at = 0

        missing = [
            name
            for name, value in (
                ("ASC_KEY_ID", self.kid),
                ("ASC_ISSUER_ID", self.iss),
                ("ASC_KEY_P8", self.key),
                ("ASC_VENDOR_NUMBER", self.vendor),
            )
            if not value
        ]
        if missing:
            raise SystemExit("Не заданы секреты: " + ", ".join(missing))

    def token(self, force=False):
        now = int(time.time())
        if force or not self._token or now - self._token_at > 600:
            self._token = jwt.encode(
                {
                    "iss": self.iss,
                    "iat": now,
                    "exp": now + 900,
                    "aud": "appstoreconnect-v1",
                },
                make_key(self.key),
                algorithm="ES256",
                headers={"kid": self.kid},
            )
            self._token_at = now
        return self._token

    def get_json(self, path, params=None):
        params = dict(params or {})
        for attempt in range(6):
            r = requests.get(
                BASE + path,
                headers={"Authorization": "Bearer " + self.token()},
                params=params,
                timeout=120,
            )
            if r.status_code == 401 and attempt == 0:
                self.token(force=True)
                continue
            if r.status_code == 429 or r.status_code >= 500:
                wait = int(r.headers.get("Retry-After", "0") or 0)
                time.sleep(wait if wait > 0 else min(60, 5 * (attempt + 1)))
                continue
            if r.status_code != 200:
                raise SystemExit(
                    f"Ошибка {path}: HTTP {r.status_code}: {r.text[:1000]}"
                )
            return r.json()
        raise SystemExit(f"Не удалось получить {path} после повторов")

    def get_report(self, frequency, report_date):
        params = {
            "filter[frequency]": frequency,
            "filter[reportDate]": report_date,
            "filter[reportSubType]": "SUMMARY",
            "filter[reportType]": "SALES",
            "filter[vendorNumber]": self.vendor,
            "filter[version]": "1_0",
        }
        for attempt in range(6):
            r = requests.get(
                BASE + "/v1/salesReports",
                headers={"Authorization": "Bearer " + self.token()},
                params=params,
                timeout=120,
            )
            if r.status_code == 404:
                return None
            if r.status_code == 401 and attempt == 0:
                self.token(force=True)
                continue
            if r.status_code == 429 or r.status_code >= 500:
                wait = int(r.headers.get("Retry-After", "0") or 0)
                time.sleep(wait if wait > 0 else min(60, 5 * (attempt + 1)))
                continue
            if r.status_code != 200:
                raise SystemExit(
                    f"Ошибка salesReports ({frequency} {report_date}): "
                    f"HTTP {r.status_code}: {r.text[:1000]}"
                )
            return parse_report(r.content)
        raise SystemExit(
            f"Не удалось скачать отчёт ({frequency} {report_date}) после повторов"
        )


def parse_report(content):
    if not content:
        return []
    if content[:2] == b"\x1f\x8b":
        try:
            content = gzip.decompress(content)
        except OSError:
            pass
    text = content.decode("utf-8-sig", errors="replace")
    reader = csv.DictReader(io.StringIO(text), delimiter="\t")
    rows = []
    for row in reader:
        clean = {
            (k or "").strip(): (v or "").strip()
            for k, v in row.items()
            if k is not None
        }
        if any(clean.values()):
            rows.append(clean)
    return rows


def earliest_app_date(client):
    j = client.get_json(
        "/v1/apps",
        {"filter[bundleId]": BUNDLE_ID},
    )
    apps = j.get("data", [])
    if not apps:
        raise SystemExit("Приложение не найдено: " + BUNDLE_ID)
    aid = apps[0]["id"]

    j = client.get_json(
        f"/v1/apps/{aid}/appStoreVersions",
        {
            "filter[platform]": "IOS",
            "fields[appStoreVersions]": "versionString,createdDate",
            "limit": 200,
        },
    )
    dates = []
    for v in j.get("data", []):
        value = (v.get("attributes") or {}).get("createdDate")
        if value:
            try:
                dates.append(date.fromisoformat(value[:10]))
            except ValueError:
                pass
    return aid, (min(dates) if dates else FALLBACK_START)


def dec(value):
    text = str(value or "").strip().replace(",", "")
    if not text:
        return Decimal("0")
    try:
        return Decimal(text)
    except InvalidOperation:
        return Decimal("0")


def fmt_int(value):
    value = dec(value)
    if value == value.to_integral_value():
        return f"{int(value):,}".replace(",", " ")
    return f"{value:,.2f}".replace(",", " ")


def fmt_money(value):
    return f"{value:,.2f}".replace(",", " ")


def product_kind(pt):
    p = (pt or "").strip().upper()
    if p in {"1", "1F", "1T", "1E", "1EP", "1EU", "F1", "1-B", "F1-B"}:
        return "download"
    if p in {"7", "7F", "7T", "F7"}:
        return "update"
    if p in {"3", "3F"}:
        return "redownload"
    if p.startswith("IA") or p.startswith("FI"):
        return "iap"
    return "other"


def parse_us_date(value):
    text = (value or "").strip()
    for fmt in ("%m/%d/%Y", "%Y-%m-%d", "%m/%d/%y"):
        try:
            return datetime.strptime(text, fmt).date().isoformat()
        except ValueError:
            pass
    return None


def filter_for_app(rows, app_id):
    target = str(app_id).strip()
    return [
        row
        for row in rows
        if (row.get("Apple Identifier") or "").strip() == target
    ]


def collect_all_time(client):
    today = datetime.now(timezone.utc).date()
    yesterday = today - timedelta(days=1)
    app_id, first_date = earliest_app_date(client)
    print(f"App ID: {app_id}; первая версия в ASC создана: {first_date}; сегодня {today}")

    if first_date > yesterday:
        return [], {"daily_ok": 0, "daily_missing": 0, "yearly_ok": 0, "yearly_missing": 0}

    daily_floor = yesterday - timedelta(days=365)
    daily_cover_start = max(first_date, daily_floor)

    rows = []
    stats = {
        "daily_ok": 0,
        "daily_missing": 0,
        "yearly_ok": 0,
        "yearly_missing": 0,
    }
    completed_years_ok = set()

    # Годовые отчёты за годы, которые целиком или частично старше окна DAILY.
    for year in range(first_date.year, yesterday.year):
        if date(year, 1, 1) >= daily_cover_start:
            continue
        report = client.get_report("YEARLY", str(year))
        if report is None:
            stats["yearly_missing"] += 1
            print(f"  YEARLY {year}: отчёта нет (404)")
            continue
        report = filter_for_app(report, app_id)
        stats["yearly_ok"] += 1
        completed_years_ok.add(year)
        for row in report:
            row["_report_frequency"] = "YEARLY"
            row["_report_date"] = str(year)
        rows.extend(report)
        print(f"  YEARLY {year}: строк {len(report)}")

    daily_begin = daily_cover_start
    for year in sorted(completed_years_ok):
        if daily_begin.year == year:
            daily_begin = date(year + 1, 1, 1)

    total_days = (yesterday - daily_begin).days + 1 if daily_begin <= yesterday else 0
    print(f"DAILY: {daily_begin} .. {yesterday}, дней {total_days}")
    day = daily_begin
    processed = 0
    while day <= yesterday:
        report = client.get_report("DAILY", day.isoformat())
        processed += 1
        if report is None:
            stats["daily_missing"] += 1
        else:
            report = filter_for_app(report, app_id)
            stats["daily_ok"] += 1
            for row in report:
                row["_report_frequency"] = "DAILY"
                row["_report_date"] = day.isoformat()
            rows.extend(report)
        if processed % 30 == 0:
            print(f"  обработано дней: {processed}/{total_days}")
        day += timedelta(days=1)
    print(f"  готово: дневных отчётов {stats['daily_ok']}, пустых/404 {stats['daily_missing']}")
    return rows, stats


def collect_probe(client):
    yesterday = datetime.now(timezone.utc).date() - timedelta(days=1)
    app_id, _ = earliest_app_date(client)
    report = client.get_report("DAILY", yesterday.isoformat())
    if report is None:
        print(f"DAILY {yesterday}: отчёта нет (404) — доступа/данных за вчера нет")
        return [], {"probe_date": yesterday.isoformat()}
    report = filter_for_app(report, app_id)
    print(f"DAILY {yesterday}: строк по нашему приложению {len(report)}")
    if report:
        print("колонки:", ", ".join(report[0].keys()))
        for row in report[:10]:
            print(row)
    return report, {"probe_date": yesterday.isoformat()}


def make_summary(rows, stats, mode):
    totals = defaultdict(Decimal)
    by_kind = defaultdict(Decimal)
    by_type = defaultdict(Decimal)
    by_country = defaultdict(Decimal)
    by_version = defaultdict(Decimal)
    by_period = defaultdict(Decimal)
    by_currency = defaultdict(Decimal)
    periods_seen = {}

    for row in rows:
        units = dec(row.get("Units"))
        proceeds = dec(row.get("Developer Proceeds"))
        currency = (row.get("Currency of Proceeds") or "").strip()
        pt = (row.get("Product Type Identifier") or "").strip()
        kind = product_kind(pt)
        country = (row.get("Country Code") or "").strip() or "—"
        version = (row.get("Version") or "").strip() or "—"
        period = parse_us_date(row.get("Begin Date")) or row.get("_report_date") or "—"
        freq = row.get("_report_frequency", "")

        totals["units"] += units
        totals["proceeds"] += proceeds
        by_kind[kind] += units
        by_type[pt or "—"] += units
        by_country[country] += units
        by_version[version] += units
        by_period[period] += units
        if currency:
            by_currency[currency] += proceeds
        periods_seen[period] = freq

    total_units = totals["units"]
    lines = []
    lines.append("# App Store: Sales & Trends")
    lines.append("")
    lines.append(f"Обновлено: {datetime.now(timezone.utc).strftime('%Y-%m-%d %H:%M UTC')}")
    lines.append(f"Режим: {mode}")
    if mode == "probe":
        lines.append(f"Проверочный день: {stats.get('probe_date')}")
    else:
        lines.append(f"Отчётов: дневных {stats.get('daily_ok', 0)}, годовых {stats.get('yearly_ok', 0)}")
        lines.append(
            f"Пропусков (404): дневных {stats.get('daily_missing', 0)}, "
            f"годовых {stats.get('yearly_missing', 0)}"
        )
    lines.append("")
    lines.append("## Итого за всё время")
    lines.append("")
    lines.append("| Показатель | Значение |")
    lines.append("|---|---:|")
    lines.append(f"| Всего единиц (Units) | {fmt_int(total_units)} |")
    lines.append(f"| Загрузки (download) | {fmt_int(by_kind.get('download', 0))} |")
    lines.append(f"| Обновления (update) | {fmt_int(by_kind.get('update', 0))} |")
    lines.append(f"| Повторные загрузки (redownload) | {fmt_int(by_kind.get('redownload', 0))} |")
    if by_kind.get("iap"):
        lines.append(f"| In-App Purchase | {fmt_int(by_kind.get('iap', 0))} |")
    if by_kind.get("other"):
        lines.append(f"| Прочее | {fmt_int(by_kind.get('other', 0))} |")
    if by_currency:
        for cur, amount in sorted(by_currency.items(), key=lambda x: (-x[1], x[0])):
            lines.append(f"| Developer Proceeds, {cur} | {fmt_money(amount)} |")
    else:
        lines.append("| Developer Proceeds | 0.00 |")
    lines.append("")

    def table(title, mapping, unit=True, limit=None):
        if not mapping:
            return
        items = sorted(mapping.items(), key=lambda x: (-x[1], str(x[0])))
        if limit:
            items = items[:limit]
        lines.append(f"## {title}")
        lines.append("")
        lines.append("| Ключ | Значение |")
        lines.append("|---|---:|")
        for key, value in items:
            val = fmt_int(value) if unit else fmt_money(value)
            lines.append(f"| {key} | {val} |")
        if limit and len(mapping) > limit:
            lines.append(f"\nПоказаны первые {limit}; полный список — в CSV-артефакте.")
        lines.append("")

    table("По типам продукта (Product Type Identifier)", by_type, limit=30)
    table("По версиям", by_version, limit=30)
    table("По странам", by_country, limit=50)
    table("По периодам (Begin Date)", by_period, limit=120)
    return "\n".join(lines) + "\n", {
        "by_country": by_country,
        "by_version": by_version,
        "by_period": by_period,
        "by_type": by_type,
        "by_currency": by_currency,
    }


def save_artifacts(rows, summary_md, extra):
    OUT.mkdir(parents=True, exist_ok=True)
    (OUT / "summary.md").write_text(summary_md, encoding="utf-8")
    (OUT / "summary.txt").write_text(summary_md, encoding="utf-8")

    def write_csv(name, rows_list, fieldnames=None):
        if not rows_list:
            return
        if fieldnames is None:
            fieldnames = []
            seen = set()
            for row in rows_list:
                for key in row:
                    if key not in seen:
                        seen.add(key)
                        fieldnames.append(key)
        with (OUT / name).open("w", newline="", encoding="utf-8-sig") as f:
            writer = csv.DictWriter(f, fieldnames=fieldnames, extrasaction="ignore")
            writer.writeheader()
            writer.writerows(rows_list)

    if rows:
        ordered = []
        for row in rows:
            item = {
                "_report_frequency": row.get("_report_frequency", ""),
                "_report_date": row.get("_report_date", ""),
            }
            for key, value in row.items():
                if not key.startswith("_"):
                    item[key] = value
            ordered.append(item)
        write_csv("rows.csv", ordered)

    for name in ("by_country", "by_version", "by_period", "by_type"):
        mapping = extra.get(name, {})
        if mapping:
            write_csv(
                f"{name}.csv",
                [
                    {name: key, "value": str(value)}
                    for key, value in sorted(mapping.items(), key=lambda x: (-x[1], str(x[0])))
                ],
            )
    if extra.get("by_currency"):
        write_csv(
            "proceeds_by_currency.csv",
            [
                {"currency": key, "proceeds": str(value)}
                for key, value in sorted(extra["by_currency"].items())
            ],
        )


def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else "all"
    if mode not in ("all", "probe"):
        raise SystemExit("Неизвестный режим: " + mode + " (ожидается all или probe)")

    client = Client()
    if mode == "probe":
        rows, stats = collect_probe(client)
    else:
        rows, stats = collect_all_time(client)

    summary_md, extra = make_summary(rows, stats, mode)
    save_artifacts(rows, summary_md, extra)
    print()
    print(summary_md)
    step_summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if step_summary:
        with open(step_summary, "a", encoding="utf-8") as f:
            f.write(summary_md)


if __name__ == "__main__":
    main()
