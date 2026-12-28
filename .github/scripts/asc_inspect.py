#!/usr/bin/env python3
"""Краткий отчёт о состоянии приложения в App Store Connect (без секретов)."""
import json
import os
import time

import jwt
import requests

BASE = "https://api.appstoreconnect.apple.com"
KID = os.environ["ASC_KEY_ID"].strip()
ISS = os.environ["ASC_ISSUER_ID"].strip()
KEY = os.environ["ASC_KEY_P8"]


def make_key(text):
    body = "".join(
        text.replace("-----BEGIN PRIVATE KEY-----", "")
        .replace("-----END PRIVATE KEY-----", "")
        .split()
    )
    return "-----BEGIN PRIVATE KEY-----\n" + "\n".join(
        body[i : i + 64] for i in range(0, len(body), 64)
    ) + "\n-----END PRIVATE KEY-----\n"


TOKEN = jwt.encode(
    {"iss": ISS, "iat": int(time.time()), "exp": int(time.time()) + 900, "aud": "appstoreconnect-v1"},
    make_key(KEY),
    algorithm="ES256",
    headers={"kid": KID},
)
H = {"Authorization": "Bearer " + TOKEN}


def get(path, params=None):
    r = requests.get(BASE + path, headers=H, params=params, timeout=60)
    try:
        return r.status_code, r.json()
    except Exception:
        return r.status_code, {"raw": r.text[:300]}


def dump(label, obj):
    print(f"### {label}")
    print(json.dumps(obj, ensure_ascii=False, indent=1)[:20000])


code, apps = get("/v1/apps", {"filter[bundleId]": "ru.palmdate.app"})
if code != 200 or not apps.get("data"):
    print("APPS_ERROR", code, str(apps)[:1000])
    raise SystemExit(1)
app = apps["data"][0]
app_id = app["id"]
print("APP", app_id, json.dumps(app["attributes"], ensure_ascii=False))

code, versions = get(
    f"/v1/apps/{app_id}/appStoreVersions",
    {"filter[platform]": "IOS", "limit": 20, "include": "build"},
)
dump("VERSIONS", versions)

for v in versions.get("data", []):
    vid = v["id"]
    code, locs = get(f"/v1/appStoreVersions/{vid}/appStoreVersionLocalizations", {"limit": 50})
    dump(f"VERSION {v['attributes'].get('versionString')} LOCS", locs)
    for loc in locs.get("data", []):
        lid = loc["id"]
        code, sets = get(
            f"/v1/appStoreVersionLocalizations/{lid}/appScreenshotSets",
            {"include": "appScreenshots", "limit": 50},
        )
        dump(f"SCREENSHOT SETS {loc['attributes'].get('locale')}", sets)
        code, psets = get(
            f"/v1/appStoreVersionLocalizations/{lid}/appPreviewSets",
            {"include": "appPreviews", "limit": 50},
        )
        # печатаем только состояние/ошибки превью, без длинных uploadOperations
        for inc in psets.get("included", []):
            if inc.get("type") == "appPreviews":
                a = inc.get("attributes", {})
                print("PREVIEW", loc["attributes"].get("locale"), inc.get("id"),
                      a.get("videoDeliveryState"), a.get("fileName"), a.get("previewFrameTimeCode"))
    code, rev = get(f"/v1/appStoreVersions/{vid}/appStoreReviewDetail")
    dump(f"REVIEW DETAIL {v['attributes'].get('versionString')}", rev)

code, infos = get(
    f"/v1/apps/{app_id}/appInfos",
    {"include": "appInfoLocalizations,ageRatingDeclaration,primaryCategory,secondaryCategory", "limit": 20},
)
dump("APP INFOS", infos)

code, localizations = get("/v1/apps/{}/appStoreVersions".format(app_id))

# Возможные способы узнать про приватность/соглашения (если API не поддерживает — будет ошибка)
for label, path in [
    ("APP DATA USAGES", f"/v1/apps/{app_id}/appDataUsages"),
    ("AGREEMENTS", "/v1/agreements"),
    ("PRICING", f"/v1/apps/{app_id}/appPriceSchedules"),
    ("AVAILABILITY", f"/v1/apps/{app_id}/appAvailabilityV2"),
]:
    code, res = get(path)
    print(f"### {label} HTTP {code}")
    print(json.dumps(res, ensure_ascii=False)[:1500])
