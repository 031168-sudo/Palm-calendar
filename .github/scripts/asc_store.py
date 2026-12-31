#!/usr/bin/env python3
"""Заполняет карточку App Store (тексты, категории, возрастной рейтинг) и загружает скриншоты.

Запуск:
  python3 asc_store.py metadata
  python3 asc_store.py screenshots <папка с final/ru/iphone/*.png ...>
Безопасно запускать повторно: значения обновляются, наборы скриншотов пересоздаются.
"""
import hashlib
import json
import os
import sys
import time
from pathlib import Path

import jwt
import requests

BASE = "https://api.appstoreconnect.apple.com"
ROOT = Path(__file__).resolve().parents[2]
META = json.loads((ROOT / "docs/appstore/metadata.json").read_text(encoding="utf-8"))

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
H = {"Authorization": "Bearer " + TOKEN, "Content-Type": "application/json"}


def api(method, path, body=None, ok=None, quiet=False):
    r = requests.request(
        method, BASE + path, headers=H, data=json.dumps(body) if body is not None else None
    )
    if ok is None:
        ok = (200, 201, 204)
    if r.status_code not in ok:
        if not quiet:
            print(f"ERROR {method} {path} -> {r.status_code} {r.text[:800]}")
        return None
    try:
        return r.json() if r.text else {}
    except Exception:
        return {}


def app_id():
    r = api("GET", "/v1/apps", ok=(200,))
    # фильтр не везде поддерживается в query прямо; берём по bundleId
    r = requests.get(BASE + "/v1/apps", headers={"Authorization": "Bearer " + TOKEN},
                     params={"filter[bundleId]": META["bundleId"]})
    data = r.json().get("data", [])
    if not data:
        raise SystemExit("App not found: " + r.text[:300])
    return data[0]["id"]


def find_version(aid):
    r = requests.get(BASE + f"/v1/apps/{aid}/appStoreVersions", headers={"Authorization": "Bearer " + TOKEN},
                     params={"filter[platform]": "IOS", "limit": 50})
    versions = r.json().get("data", [])
    for v in versions:
        if v["attributes"]["versionString"] == META["version"]:
            return v
    raise SystemExit(f"Version {META['version']} not found: " + str([v['attributes']['versionString'] for v in versions]))


def get_app_info(aid):
    r = requests.get(BASE + f"/v1/apps/{aid}/appInfos", headers={"Authorization": "Bearer " + TOKEN},
                     params={"include": "appInfoLocalizations,ageRatingDeclaration", "limit": 20})
    j = r.json()
    info = None
    for x in j.get("data", []):
        info = x
        break
    if not info:
        raise SystemExit("appInfo not found: " + r.text[:300])
    locs = {x["id"]: x for x in j.get("included", []) if x["type"] == "appInfoLocalizations"}
    age = next((x for x in j.get("included", []) if x["type"] == "ageRatingDeclarations"), None)
    return info, locs, age


def patch(path, typ, rid, attrs):
    return api("PATCH", path, {"data": {"type": typ, "id": rid, "attributes": attrs}})


def update_metadata():
    aid = app_id()
    ver = find_version(aid)
    vid = ver["id"]
    print("app", aid, "version", ver["attributes"]["versionString"], vid)

    # Название/права/релиз
    res = patch(f"/v1/appStoreVersions/{vid}", "appStoreVersions", vid,
                {"copyright": META["copyright"], "releaseType": "AFTER_APPROVAL"})
    print("version attrs:", "ok" if res else "fail")
    res = api("PATCH", f"/v1/apps/{aid}", {"data": {"type": "apps", "id": aid, "attributes": {
        "contentRightsDeclaration": "DOES_NOT_USE_THIRD_PARTY_CONTENT"}}})
    print("app content rights:", "ok" if res else "fail")

    # Инфо приложения: локализации, возрастной рейтинг, категории
    info, ilocs, age = get_app_info(aid)
    iid = info["id"]
    for loc, data in META["locales"].items():
        existing = next((x for x in ilocs.values() if x["attributes"].get("locale") == loc), None)
        attrs = {
            "name": data["name"],
            "subtitle": data["subtitle"],
            "privacyPolicyUrl": META["urls"][loc]["privacy"],
        }
        if existing:
            res = patch(f"/v1/appInfoLocalizations/{existing['id']}", "appInfoLocalizations", existing["id"], attrs)
            print("appInfoLoc update", loc, "ok" if res else "fail")
        else:
            res = api("POST", "/v1/appInfoLocalizations", {"data": {
                "type": "appInfoLocalizations", "attributes": {"locale": loc, **attrs},
                "relationships": {"appInfo": {"data": {"type": "appInfos", "id": iid}}}}})
            print("appInfoLoc create", loc, "ok" if res else "fail")

    if age:
        booleans = ["advertising", "gambling", "healthOrWellnessTopics", "lootBox", "messagingAndChat",
                    "parentalControls", "ageAssurance", "userGeneratedContent", "socialMedia",
                    "socialMediaAgeRestricted", "sharedLocation", "datingAndRelationships",
                    "unrestrictedWebAccess"]
        strings = {k: "NONE" for k in [
            "alcoholTobaccoOrDrugUseOrReferences", "contests", "gamblingSimulated", "gunsOrOtherWeapons",
            "medicalOrTreatmentInformation", "profanityOrCrudeHumor", "sexualContentGraphicAndNudity",
            "sexualContentOrNudity", "horrorOrFearThemes", "matureOrSuggestiveThemes",
            "violenceCartoonOrFantasy", "violenceRealisticProlongedGraphicOrSadistic", "violenceRealistic",
        ]}
        attrs = {**{k: False for k in booleans}, **strings,
                 "ageRatingOverrideV2": "NONE", "koreaAgeRatingOverride": "NONE"}
        res = patch(f"/v1/ageRatingDeclarations/{age['id']}", "ageRatingDeclarations", age["id"], attrs)
        print("age rating:", "ok" if res else "fail")

    # Категории: Продуктивность; вторая — Бизнес (если API примет)
    res = api("PATCH", f"/v1/appInfos/{iid}", {"data": {"type": "appInfos", "id": iid, "relationships": {
        "primaryCategory": {"data": {"type": "appCategories", "id": "PRODUCTIVITY"}},
        "secondaryCategory": {"data": {"type": "appCategories", "id": "BUSINESS"}}}}})
    print("categories:", "ok" if res else "fail")

    # Локализации версии: описание, ключевые слова, ссылки
    r = requests.get(BASE + f"/v1/appStoreVersions/{vid}/appStoreVersionLocalizations",
                     headers={"Authorization": "Bearer " + TOKEN}, params={"limit": 50})
    vloc = {x["attributes"]["locale"]: x for x in r.json().get("data", [])}
    for loc, data in META["locales"].items():
        existing = vloc.get(loc)
        attrs = {
            "description": data["description"],
            "keywords": data["keywords"],
            "promotionalText": data["promotionalText"],
            # whatsNew для первой версии Apple через API не даёт менять
            # (STATE_ERROR: Attribute 'whatsNew' cannot be edited at this time).
            "supportUrl": META["urls"][loc]["support"],
            "marketingUrl": META["urls"][loc]["marketing"],
        }
        if existing:
            res = patch(f"/v1/appStoreVersionLocalizations/{existing['id']}", "appStoreVersionLocalizations",
                        existing["id"], attrs)
            print("versionLoc update", loc, "ok" if res else "fail")
        else:
            res = api("POST", "/v1/appStoreVersionLocalizations", {"data": {
                "type": "appStoreVersionLocalizations", "attributes": {"locale": loc, **attrs},
                "relationships": {"appStoreVersion": {"data": {"type": "appStoreVersions", "id": vid}}}}})
            print("versionLoc create", loc, "ok" if res else "fail")


def update_urls():
    """Обновляет только ссылки (политика, поддержка, сайт) — можно и для опубликованной версии."""
    aid = app_id()
    info, ilocs, _ = get_app_info(aid)
    for loc, data in META["urls"].items():
        existing = next((x for x in ilocs.values() if x["attributes"].get("locale") == loc), None)
        if not existing:
            print("appInfoLoc not found", loc)
            continue
        res = patch(f"/v1/appInfoLocalizations/{existing['id']}", "appInfoLocalizations",
                    existing["id"], {"privacyPolicyUrl": data["privacy"]})
        print("privacy", loc, data["privacy"], "ok" if res else "fail")

    ver = find_version(aid)
    vid = ver["id"]
    r = requests.get(BASE + f"/v1/appStoreVersions/{vid}/appStoreVersionLocalizations",
                     headers={"Authorization": "Bearer " + TOKEN}, params={"limit": 50})
    vloc = {x["attributes"]["locale"]: x for x in r.json().get("data", [])}
    for loc, data in META["urls"].items():
        existing = vloc.get(loc)
        if not existing:
            print("versionLoc not found", loc)
            continue
        res = patch(f"/v1/appStoreVersionLocalizations/{existing['id']}", "appStoreVersionLocalizations",
                    existing["id"], {"supportUrl": data["support"], "marketingUrl": data["marketing"]})
        print("support/marketing", loc, data["support"], data["marketing"], "ok" if res else "fail")


def upload_file(url, data, headers):
    r = requests.put(url, headers=headers, data=data)
    if r.status_code >= 300:
        print("upload error", r.status_code, r.text[:400])
        return False
    return True


def upload_screenshots(shots_dir):
    shots_dir = Path(shots_dir)
    aid = app_id()
    ver = find_version(aid)
    vid = ver["id"]
    r = requests.get(BASE + f"/v1/appStoreVersions/{vid}/appStoreVersionLocalizations",
                     headers={"Authorization": "Bearer " + TOKEN}, params={"limit": 50})
    vloc = {x["attributes"]["locale"]: x for x in r.json().get("data", [])}
    for loc in META["locales"]:
        if loc not in vloc:
            print("no localization", loc); continue
        lid = vloc[loc]["id"]

        r = requests.get(BASE + f"/v1/appStoreVersionLocalizations/{lid}/appScreenshotSets",
                         headers={"Authorization": "Bearer " + TOKEN}, params={"limit": 50})
        existing = {s["attributes"]["screenshotDisplayType"]: s["id"] for s in r.json().get("data", [])}
        for device, display in [("iphone", "APP_IPHONE_61"), ("ipad", "APP_IPAD_PRO_3GEN_129")]:
            files = sorted((shots_dir / loc / device).glob("*.png"))
            if not files:
                print("no files", loc, device); continue
            if display in existing:
                api("DELETE", f"/v1/appScreenshotSets/{existing[display]}", ok=(200, 204))
            res = api("POST", "/v1/appScreenshotSets", {"data": {
                "type": "appScreenshotSets",
                "attributes": {"screenshotDisplayType": display},
                "relationships": {"appStoreVersionLocalization": {
                    "data": {"type": "appStoreVersionLocalizations", "id": lid}}}}})
            if not res:
                print("set create failed", loc, device, display); continue
            sid = res["data"]["id"]
            print("set", loc, device, display, sid)
            for f in files:
                content = f.read_bytes()
                checksum = hashlib.md5(content).hexdigest()
                payload = {
                    "data": {
                        "type": "appScreenshots",
                        "attributes": {"fileSize": len(content), "fileName": f.name},
                        "relationships": {"appScreenshotSet": {"data": {"type": "appScreenshotSets", "id": sid}}},
                    }
                }
                r = requests.post(BASE + "/v1/appScreenshots", headers=H, data=json.dumps(payload))
                if r.status_code not in (200, 201):
                    print("shot create failed", f, r.status_code, r.text[:500]); continue
                shot = r.json()["data"]
                shid = shot["id"]
                ok = True
                for op in shot["attributes"].get("uploadOperations", []):
                    hh = {x["name"]: x["value"] for x in op["requestHeaders"]}
                    ok = ok and upload_file(op["url"], content[op["offset"]:op["offset"] + op["length"]], hh)
                if not ok:
                    print("upload failed", f); continue
                rr = requests.patch(BASE + f"/v1/appScreenshots/{shid}", headers=H, data=json.dumps({"data": {
                    "type": "appScreenshots", "id": shid,
                    "attributes": {"uploaded": True, "sourceFileChecksum": checksum}}}))
                if rr.status_code >= 300:
                    print("commit failed", f, rr.status_code, rr.text[:500])
                else:
                    print("uploaded", loc, device, f.name)


def attach_build():
    aid = app_id()
    ver = find_version(aid)
    vid = ver["id"]
    r = requests.get(BASE + "/v1/builds", headers={"Authorization": "Bearer " + TOKEN}, params={
        "filter[app]": aid, "filter[preReleaseVersion.version]": META["version"],
        "limit": 20, "sort": "-uploadedDate"})
    builds = r.json().get("data", [])
    valid = [b for b in builds if b["attributes"].get("processingState") == "VALID"]
    print("builds:", [(b["attributes"].get("version"), b["attributes"].get("processingState")) for b in builds[:5]])
    if not valid:
        print("no VALID build for", META["version"])
        return
    b = valid[0]
    res = api("PATCH", f"/v1/appStoreVersions/{vid}/relationships/build", {
        "data": {"type": "builds", "id": b["id"]}})
    print("attach build", b["attributes"].get("version"), "ok" if res is not None else "fail")


def update_review():
    """Заполняет App Review Information (контакт берётся из секретов, в репозиторий не пишется)."""
    aid = app_id()
    vid = find_version(aid)["id"]
    first = os.environ.get("ASC_REVIEW_FIRST", "").strip()
    last = os.environ.get("ASC_REVIEW_LAST", "").strip()
    phone = os.environ.get("ASC_REVIEW_PHONE", "").strip()
    email = os.environ.get("ASC_REVIEW_EMAIL", "").strip()
    if not (first and last and phone and email):
        raise SystemExit("Нужны секреты ASC_REVIEW_FIRST, ASC_REVIEW_LAST, ASC_REVIEW_PHONE, ASC_REVIEW_EMAIL")
    notes_file = ROOT / "docs/appstore/review_notes.txt"
    if notes_file.exists():
        notes = notes_file.read_text(encoding="utf-8").strip()
    else:
        notes = (
            "DateBook is an offline calendar and lightweight CRM. No account, no server, "
            "no analytics or third-party SDKs; events and contacts stay on the device. "
            "On first launch please allow access to the calendar and contacts. "
            "No demo account is required. Russian and English are supported."
        )
    attrs = {
        "contactFirstName": first,
        "contactLastName": last,
        "contactPhone": phone,
        "contactEmail": email,
        "demoAccountRequired": False,
        "notes": notes,
    }
    r = requests.get(BASE + f"/v1/appStoreVersions/{vid}/appStoreReviewDetail",
                     headers={"Authorization": "Bearer " + TOKEN})
    existing = r.json().get("data") if r.status_code == 200 else None
    if existing:
        res = patch(f"/v1/appStoreReviewDetails/{existing['id']}", "appStoreReviewDetails",
                    existing["id"], attrs)
        print("review detail update:", "ok" if res else "fail")
    else:
        res = api("POST", "/v1/appStoreReviewDetails", {"data": {
            "type": "appStoreReviewDetails",
            "attributes": attrs,
            "relationships": {"appStoreVersion": {"data": {"type": "appStoreVersions", "id": vid}}},
        }})
        print("review detail create:", "ok" if res else "fail")


def upload_previews():
    """Загружает App Previews (видео) для iPhone 6.3" из docs/appstore/DateBook-appstore-preview-*.mp4."""
    aid = app_id()
    vid = find_version(aid)["id"]
    r = requests.get(BASE + f"/v1/appStoreVersions/{vid}/appStoreVersionLocalizations",
                     headers={"Authorization": "Bearer " + TOKEN}, params={"limit": 50})
    vloc = {x["attributes"]["locale"]: x for x in r.json().get("data", [])}
    files = {
        "ru": ROOT / "docs/appstore/DateBook-appstore-preview-ru.mp4",
        "en-US": ROOT / "docs/appstore/DateBook-appstore-preview-en-US.mp4",
    }
    for loc, path in files.items():
        if loc not in vloc:
            print("no localization", loc)
            continue
        if not path.exists():
            print("no video file", path)
            continue
        lid = vloc[loc]["id"]
        rr = requests.get(BASE + f"/v1/appStoreVersionLocalizations/{lid}/appPreviewSets",
                          headers={"Authorization": "Bearer " + TOKEN}, params={"limit": 50})
        sets = rr.json().get("data", [])
        existing = next((s for s in sets if s["attributes"].get("previewType") == "IPHONE_61"), None)
        if existing:
            sid = existing["id"]
            # если в наборе уже есть видео — удаляем, чтобы не плодить дубли
            rp = requests.get(BASE + f"/v1/appPreviewSets/{sid}/appPreviews",
                              headers={"Authorization": "Bearer " + TOKEN}, params={"limit": 20})
            for p in rp.json().get("data", []):
                api("DELETE", f"/v1/appPreviews/{p['id']}", ok=(200, 204))
            print("preview set reuse", loc, sid)
        else:
            res = api("POST", "/v1/appPreviewSets", {"data": {
                "type": "appPreviewSets",
                "attributes": {"previewType": "IPHONE_61"},
                "relationships": {"appStoreVersionLocalization": {
                    "data": {"type": "appStoreVersionLocalizations", "id": lid}}}}})
            if not res:
                print("preview set create failed", loc)
                continue
            sid = res["data"]["id"]
            print("preview set", loc, sid)
        content = path.read_bytes()
        checksum = hashlib.md5(content).hexdigest()
        payload = {"data": {
            "type": "appPreviews",
            "attributes": {"fileName": path.name, "fileSize": len(content)},
            "relationships": {"appPreviewSet": {"data": {"type": "appPreviewSets", "id": sid}}},
        }}
        r = requests.post(BASE + "/v1/appPreviews", headers=H, data=json.dumps(payload))
        if r.status_code not in (200, 201):
            print("preview create failed", loc, r.status_code, r.text[:500])
            continue
        preview = r.json()["data"]
        pid = preview["id"]
        ok = True
        for op in preview["attributes"].get("uploadOperations", []):
            hh = {x["name"]: x["value"] for x in op["requestHeaders"]}
            ok = ok and upload_file(op["url"], content[op["offset"]:op["offset"] + op["length"]], hh)
        if not ok:
            print("preview upload failed", loc)
            continue
        rr = requests.patch(BASE + f"/v1/appPreviews/{pid}", headers=H, data=json.dumps({"data": {
            "type": "appPreviews", "id": pid,
            "attributes": {"uploaded": True, "sourceFileChecksum": checksum}}}))
        if rr.status_code >= 300:
            print("preview commit failed", loc, rr.status_code, rr.text[:500])
        else:
            print("uploaded preview", loc, path.name, len(content), pid)


def submit_version():
    """Отправляет версию 1.0 на проверку через Review Submissions API."""
    aid = app_id()
    vid = find_version(aid)["id"]
    # существующие незавершённые отправки
    r = requests.get(BASE + f"/v1/apps/{aid}/reviewSubmissions",
                     headers={"Authorization": "Bearer " + TOKEN}, params={"limit": 20})
    existing = r.json().get("data", [])
    sub = next((s for s in existing if s["attributes"].get("state") in
                ("READY_FOR_REVIEW", "WAITING_FOR_REVIEW", "IN_REVIEW", "UNRESOLVED_ISSUES")), None)
    if sub is None:
        res = api("POST", "/v1/reviewSubmissions", {"data": {
            "type": "reviewSubmissions",
            "attributes": {"platform": "IOS"},
            "relationships": {"app": {"data": {"type": "apps", "id": aid}}},
        }})
        if not res:
            raise SystemExit("Не удалось создать review submission")
        sub = res["data"]
        print("created submission", sub["id"], sub["attributes"].get("state"))
    else:
        print("existing submission", sub["id"], sub["attributes"].get("state"))
    sub_id = sub["id"]
    # добавить версию, если её ещё нет в отправке
    ri = requests.get(BASE + f"/v1/reviewSubmissions/{sub_id}/items",
                      headers={"Authorization": "Bearer " + TOKEN}, params={"limit": 50})
    has_version = any(
        (it.get("relationships", {}).get("appStoreVersion", {}).get("data") or {}).get("id") == vid
        for it in ri.json().get("data", [])
    )
    if not has_version:
        res = api("POST", "/v1/reviewSubmissionItems", {"data": {
            "type": "reviewSubmissionItems",
            "relationships": {
                "reviewSubmission": {"data": {"type": "reviewSubmissions", "id": sub_id}},
                "appStoreVersion": {"data": {"type": "appStoreVersions", "id": vid}},
            },
        }})
        if not res:
            raise SystemExit("Не удалось добавить версию в отправку")
        print("added version to submission")
    if sub["attributes"].get("state") != "WAITING_FOR_REVIEW":
        res = api("PATCH", f"/v1/reviewSubmissions/{sub_id}", {"data": {
            "type": "reviewSubmissions", "id": sub_id,
            "attributes": {"submitted": True},
        }})
        if not res:
            raise SystemExit("Не удалось отправить на проверку")
    print("SUBMITTED", sub_id)
    rr = requests.get(BASE + f"/v1/appStoreVersions/{vid}", headers={"Authorization": "Bearer " + TOKEN})
    print("VERSION:", rr.json().get("data", {}).get("attributes", {}).get("appStoreState"))


def beta_review():
    """Отправляет последнюю VALID-сборку версии на внешнюю бета-проверку TestFlight."""
    aid = app_id()
    r = requests.get(BASE + "/v1/builds", headers={"Authorization": "Bearer " + TOKEN}, params={
        "filter[app]": aid, "filter[preReleaseVersion.version]": META["version"],
        "limit": 30, "sort": "-uploadedDate"})
    builds = r.json().get("data", [])
    valid = [b for b in builds if b["attributes"].get("processingState") == "VALID"]
    if not valid:
        raise SystemExit("Нет VALID-сборки версии " + META["version"])
    valid.sort(key=lambda b: int(b["attributes"].get("version") or 0), reverse=True)
    b = valid[0]
    bid = b["id"]
    bnum = b["attributes"].get("version")
    print("latest build", bnum, bid)
    r = requests.get(BASE + f"/v1/builds/{bid}/buildBetaDetail",
                     headers={"Authorization": "Bearer " + TOKEN})
    detail = r.json().get("data") or {}
    print("before:", detail.get("attributes", {}).get("externalBuildState"))
    res = api("POST", "/v1/betaAppReviewSubmissions", {"data": {
        "type": "betaAppReviewSubmissions",
        "relationships": {"build": {"data": {"type": "builds", "id": bid}}},
    }}, quiet=False)
    if res:
        print("BETA_REVIEW:", res["data"]["attributes"].get("betaReviewState"), "build", bnum)


if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else "metadata"
    if cmd == "metadata":
        update_metadata()
    elif cmd == "urls":
        update_urls()
    elif cmd == "screenshots":
        upload_screenshots(sys.argv[2])
    elif cmd == "build":
        attach_build()
    elif cmd == "review":
        update_review()
    elif cmd == "previews":
        upload_previews()
    elif cmd == "submit":
        submit_version()
    elif cmd == "beta_review":
        beta_review()
    else:
        raise SystemExit("unknown command " + cmd)
