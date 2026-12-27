#!/usr/bin/env python3
"""Публикация DateBook в RuStore через Public API.

Режимы:
  python3 tools/rustore_store.py inspect  # состояние приложения и версий
  python3 tools/rustore_store.py prepare  # черновик версии, тексты, скриншоты, release APK
  python3 tools/rustore_store.py submit   # отправить черновик на модерацию

Нужны переменные окружения:
  RUSTORE_KEY_ID       — ID ключа из RuStore Console -> Компания -> API RuStore
  RUSTORE_PRIVATE_KEY  — приватный ключ (PEM или base64 PKCS#8)
  GITHUB_TOKEN         — токен GitHub Actions (для скачивания APK из Releases)

Первую версию приложения (карточку) создают руками в RuStore Консоли:
API умеет добавлять версии только к уже существующему приложению.
"""
import atexit
import base64
import json
import os
import re
import struct
import sys
import tempfile
import time
from datetime import datetime, timezone
from pathlib import Path

import certifi

# public-api-m.rustore.ru подписан Russian Trusted Root CA — его нет в стандартном
# наборе сертификатов GitHub Actions, добавляем корневой сертификат к certifi.
ROOT = Path(__file__).resolve().parents[1]
_CA_BUNDLE = Path(tempfile.gettempdir()) / "rustore_ca_bundle.pem"
_CA_BUNDLE.write_bytes(
    Path(certifi.where()).read_bytes()
    + b"\n"
    + (ROOT / "docs/rustore/russian_trusted_root_ca.pem").read_bytes()
)
atexit.register(lambda: _CA_BUNDLE.unlink(missing_ok=True))
os.environ["REQUESTS_CA_BUNDLE"] = str(_CA_BUNDLE)

import requests
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding

BASE = "https://public-api-m.rustore.ru"
META = json.loads((ROOT / "docs/rustore/metadata.json").read_text(encoding="utf-8"))
PKG = META["packageName"]

KEY_ID = os.environ.get("RUSTORE_KEY_ID", "").strip()
PRIVATE_KEY = os.environ.get("RUSTORE_PRIVATE_KEY", "").strip()
GH_TOKEN = os.environ.get("GITHUB_TOKEN", "").strip()
REPO = os.environ.get("GITHUB_REPOSITORY", "031168-sudo/Palm-calendar")

_token = None
_token_expires = 0.0


def load_private_key(text):
    text = text.strip()
    if "BEGIN" in text:
        return serialization.load_pem_private_key(text.encode(), password=None)
    raw = base64.b64decode("".join(text.split()))
    try:
        return serialization.load_der_private_key(raw, password=None)
    except ValueError:
        body = base64.b64encode(raw).decode()
        lines = "\n".join(body[i : i + 64] for i in range(0, len(body), 64))
        for header in ("PRIVATE KEY", "RSA PRIVATE KEY"):
            pem = f"-----BEGIN {header}-----\n{lines}\n-----END {header}-----\n"
            try:
                return serialization.load_pem_private_key(pem.encode(), password=None)
            except ValueError:
                continue
        raise


def auth_token(force=False):
    global _token, _token_expires
    if not force and _token and time.time() < _token_expires - 30:
        return _token
    if not KEY_ID or not PRIVATE_KEY:
        raise SystemExit("Нет RUSTORE_KEY_ID / RUSTORE_PRIVATE_KEY")
    key = load_private_key(PRIVATE_KEY)
    timestamp = datetime.now(timezone.utc).isoformat(timespec="milliseconds")
    signature = base64.b64encode(
        key.sign((KEY_ID + timestamp).encode("utf-8"), padding.PKCS1v15(), hashes.SHA512())
    ).decode()
    r = requests.post(
        BASE + "/public/auth/",
        json={"keyId": KEY_ID, "timestamp": timestamp, "signature": signature},
        timeout=60,
    )
    try:
        j = r.json()
    except Exception:
        raise SystemExit(f"AUTH HTTP {r.status_code}: {r.text[:500]}")
    if r.status_code != 200 or str(j.get("code", "")).lower() != "ok":
        raise SystemExit(f"AUTH error HTTP {r.status_code}: {j.get('message') or j}")
    body = j.get("body") or {}
    tok = body.get("jwe")
    if not tok:
        raise SystemExit("AUTH: в ответе нет body.jwe")
    _token = tok
    _token_expires = time.time() + int(body.get("ttl") or 900)
    return tok


def headers():
    return {"Public-Token": auth_token()}


def api(method, path, quiet=False, **kwargs):
    r = requests.request(method, BASE + path, headers=headers(), timeout=300, **kwargs)
    try:
        j = r.json()
    except Exception:
        j = {"raw": r.text[:500]}
    if r.status_code >= 300 or str(j.get("code", "")).lower() not in ("ok", ""):
        if not quiet:
            print(f"ERROR {method} {path} -> HTTP {r.status_code}: {j.get('message') or str(j)[:800]}")
        return None, r.status_code, j
    return j, r.status_code, j


def get_all_versions():
    j, _, _ = api(
        "GET",
        f"/public/v1/application/{PKG}/version",
        params={"filterTestingType": "ALL", "page": 0, "size": 100},
    )
    if not j:
        return []
    body = j.get("body") or {}
    return body.get("content") or []


def get_apps():
    j, _, _ = api("GET", "/public/v1/application", params={"appPackage": PKG})
    if not j:
        j, _, _ = api("GET", "/public/v1/application")
    if not j:
        return []
    body = j.get("body") or {}
    return body.get("content") or []


def inspect():
    apps = get_apps()
    print("### APPS")
    for a in apps:
        print(json.dumps(a, ensure_ascii=False))
    if not apps:
        print(f"Приложение {PKG} в RuStore ещё не создано (нужно один раз добавить в Консоли)")
    versions = get_all_versions()
    print("### VERSIONS")
    for v in versions:
        print(json.dumps(v, ensure_ascii=False))
    draft = next((v for v in versions if v.get("versionStatus") == "DRAFT"), None)
    if draft:
        print("### DRAFT SCREENSHOTS")
        j, _, _ = api(
            "GET",
            f"/public/v2/application/{PKG}/version/{draft['versionId']}/image/screenshot",
            params={"size": 20, "page": 0},
        )
        print(json.dumps((j or {}).get("body"), ensure_ascii=False, indent=1))


def latest_release_apk(tmpdir):
    h = {"Accept": "application/vnd.github+json"}
    if GH_TOKEN:
        h["Authorization"] = "Bearer " + GH_TOKEN
    r = requests.get(
        f"https://api.github.com/repos/{REPO}/releases",
        headers=h,
        params={"per_page": 100},
        timeout=60,
    )
    if r.status_code != 200:
        raise SystemExit(f"GitHub releases HTTP {r.status_code}: {r.text[:400]}")
    releases = []
    for rel in r.json():
        tag = rel.get("tag_name", "")
        m = re.match(r"^build-(\d+)$", tag)
        if not m:
            continue
        apk = next(
            (a for a in rel.get("assets", []) if a["name"] == "DateBook-release.apk"),
            None,
        )
        if apk:
            releases.append((int(m.group(1)), rel, apk))
    if not releases:
        raise SystemExit("Не найден GitHub Release build-N с DateBook-release.apk")
    releases.sort(key=lambda x: x[0], reverse=True)
    build, rel, asset = releases[0]
    dest = Path(tmpdir) / asset["name"]
    # У приватного репозитория скачиваем через API-адрес ассета
    hh = {"Accept": "application/octet-stream"}
    if GH_TOKEN:
        hh["Authorization"] = "Bearer " + GH_TOKEN
    rr = requests.get(asset["url"], headers=hh, timeout=600)
    if rr.status_code != 200:
        raise SystemExit(f"APK download HTTP {rr.status_code}: {rr.text[:300]}")
    dest.write_bytes(rr.content)
    print(
        "APK:",
        rel["tag_name"],
        asset["name"],
        len(rr.content),
        "versionCode",
        build,
    )
    return dest, build


def png_size(data):
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return struct.unpack(">II", data[16:24])
    return None


def upload_screenshots(vid, tmpdir):
    shots_dir = ROOT / META.get("screenshotsDir", "docs/rustore/screenshots")
    files_list = sorted(
        list(shots_dir.glob("*.jpg")) + list(shots_dir.glob("*.png")),
        key=lambda p: int(re.sub(r"\D", "", p.stem) or 0),
    )
    if len(files_list) < 3:
        raise SystemExit(f"Нужно минимум 3 скриншота в {shots_dir}")
    orientation = META.get("screenshotOrientation", "PORTRAIT")
    stype = META.get("screenshotType", "SCREENSHOT")
    for ordinal, path in enumerate(files_list, 1):
        data = path.read_bytes()
        ext = path.suffix.lower()
        if ext == ".png":
            size = png_size(data)
            mime = "image/png"
        else:
            mime = "image/jpeg"
            size = None
            try:
                from PIL import Image
                import io

                size = Image.open(io.BytesIO(data)).size
            except Exception:
                pass
        if size and not (320 <= size[0] <= 3840 and 320 <= size[1] <= 3840):
            raise SystemExit(f"Некорректный скриншот {path.name}: размер {size}")
        if len(data) > 5 * 1024 * 1024:
            raise SystemExit(f"Скриншот больше 5 МБ: {path.name} ({len(data)} байт)")
        files = {"file": (path.name, data, mime)}
        rr = requests.post(
            BASE
            + f"/public/v2/application/{PKG}/version/{vid}/image/screenshot/{orientation}/{ordinal}/{stype}",
            headers=headers(),
            files=files,
            timeout=120,
        )
        try:
            jj = rr.json()
        except Exception:
            jj = {"raw": rr.text[:300]}
        ok = rr.status_code < 300 and str(jj.get("code", "")).lower() == "ok"
        print(
            "screenshot",
            ordinal,
            path.name,
            size,
            len(data),
            "ok" if ok else f"FAIL HTTP {rr.status_code} {jj.get('message') or str(jj)[:300]}",
        )
        if not ok:
            return False
    return True


def upload_apk(vid, apk_path):
    with apk_path.open("rb") as f:
        files = {
            "file": (
                apk_path.name,
                f,
                "application/vnd.android.package-archive",
            )
        }
        r = requests.post(
            BASE + f"/public/v1/application/{PKG}/version/{vid}/apk",
            headers=headers(),
            params={"isMainApk": "true", "servicesType": "Unknown"},
            files=files,
            timeout=900,
        )
    try:
        j = r.json()
    except Exception:
        j = {"raw": r.text[:500]}
    ok = r.status_code < 300 and str(j.get("code", "")).lower() == "ok"
    body = j.get("body") or {}
    print(
        "apk upload:",
        "ok" if ok else f"FAIL HTTP {r.status_code} {j.get('message') or str(j)[:500]}",
        "permissions:",
        sorted((body.get("permissions") or {}).keys()),
        "sdks:",
        body.get("autoDetectedSdks") or {},
    )
    return ok


def prepare():
    apps = get_apps()
    if not apps:
        raise SystemExit(
            f"Приложение {PKG} ещё не создано в RuStore Консоли — сначала добавьте карточку и первую версию вручную"
        )
    versions = get_all_versions()
    max_code = max(
        (int(v.get("versionCode") or 0) for v in versions if v.get("versionStatus") not in ("DRAFT",)),
        default=0,
    )
    print("actual versions max versionCode:", max_code)
    payload = {
        "shortDescription": META["shortDescription"],
        "fullDescription": META["fullDescription"],
        "whatsNew": META["whatsNew"],
        "publishType": META.get("publishType", "INSTANTLY"),
    }
    j, _, _ = api(
        "POST",
        f"/public/v1/application/{PKG}/version",
        json=payload,
    )
    if not j:
        raise SystemExit("Не удалось создать черновик версии")
    body = j.get("body")
    vid = body
    if isinstance(body, dict):
        vid = body.get("versionId") or body.get("content", {}).get("versionId")
    if not vid:
        raise SystemExit("Не удалось прочитать versionId из ответа: " + str(j)[:500])
    print("draft versionId:", vid)

    with tempfile.TemporaryDirectory() as tmp:
        apk_path, build = latest_release_apk(tmp)
        if build <= max_code:
            raise SystemExit(
                f"versionCode {build} не больше текущего активного {max_code}: нужен новый APK"
            )
        shots_ok = upload_screenshots(vid, tmp)
        apk_ok = upload_apk(vid, apk_path)
    if not shots_ok or not apk_ok:
        raise SystemExit("Подготовка черновика завершилась с ошибкой")
    print("PREPARE_DONE versionId", vid, "versionCode", build)


def submit():
    versions = get_all_versions()
    drafts = [v for v in versions if v.get("versionStatus") == "DRAFT"]
    if not drafts:
        raise SystemExit("Черновик версии не найден")
    drafts.sort(key=lambda v: int(v.get("versionId") or 0), reverse=True)
    vid = drafts[0]["versionId"]
    print("submitting draft versionId:", vid)
    j, _, _ = api(
        "POST",
        f"/public/v1/application/{PKG}/version/{vid}/commit",
        params={"priorityUpdate": 0},
    )
    if not j:
        raise SystemExit("Не удалось отправить черновик на модерацию")
    print("COMMITTED", vid)
    time.sleep(2)
    for v in get_all_versions():
        if int(v.get("versionId") or 0) == int(vid):
            print("VERSION STATUS:", json.dumps(v, ensure_ascii=False))


if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else "inspect"
    if cmd == "inspect":
        inspect()
    elif cmd == "prepare":
        prepare()
    elif cmd == "submit":
        submit()
    else:
        raise SystemExit("unknown mode " + cmd)
