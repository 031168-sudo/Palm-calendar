#!/usr/bin/env python3
"""Собирает скриншоты для карточки RuStore (1080×1920, 9:16) из снимков экрана приложения.

Использование: python3 docs/rustore/make_store_images.py [папка_со_снимками]
По умолчанию берёт site/assets/img/phone и пишет docs/rustore/screenshots/01_*.jpg ...
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

FONT_SERIF = "/usr/share/fonts/truetype/dejavu/DejaVuSerif-Bold.ttf"
FONT_SANS_BOLD = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"

ROOT = Path(__file__).resolve().parents[2]

# (исходный снимок, надпись сверху, заголовок)
SHOTS = [
    ("1_day.png", "Вид «День»", "Весь день\nкак на ладони"),
    ("2_agenda.png", "Вид «Список»", "Что впереди —\nодним взглядом"),
    ("3_week.png", "Вид «Неделя»", "Вся неделя\nна сетке часов"),
    ("4_month.png", "Вид «Месяц»", "Плотность дней\nвидна сразу"),
    ("6_details.png", "Карточка события", "Всё о событии\nв одном окне"),
    ("8_new.png", "Новое событие", "Начните с типа"),
    ("11_details_trip.png", "Выезд", "Адрес, маршрут\nи документы"),
    ("14_search.png", "Поиск", "Найдёт по человеку\nи заметке"),
    ("10_stats.png", "Статистика", "Звонки и встречи\nпо людям"),
]

PAPER = (248, 247, 242)
INK = (30, 58, 110)
EYEBROW = (192, 57, 43)
W, H = 1080, 1920


def fit_font(path, text, max_width, start, min_size=24):
    size = start
    while size > min_size:
        f = ImageFont.truetype(path, size)
        w = max(f.getlength(line) for line in text.split("\n"))
        if w <= max_width:
            return f
        size -= 2
    return ImageFont.truetype(path, min_size)


def compose(src, dst, eyebrow, headline):
    shot = Image.open(src).convert("RGB")
    margin_top = 70
    eb_size = 30
    head_size = 74
    head_gap = 18

    base = Image.new("RGB", (W, H), PAPER)
    draw = ImageDraw.Draw(base)

    eb_font = ImageFont.truetype(FONT_SANS_BOLD, eb_size)
    eb_w = eb_font.getlength(eyebrow)
    draw.text(((W - eb_w) / 2, margin_top), eyebrow, font=eb_font, fill=EYEBROW)

    head_font = fit_font(FONT_SERIF, headline, W - 120, head_size)
    bbox = draw.multiline_textbbox((0, 0), headline, font=head_font, align="center", spacing=head_gap)
    head_h = bbox[3] - bbox[1]
    y = margin_top + eb_size + 24
    draw.multiline_text(((W - (bbox[2] - bbox[0])) / 2 - bbox[0], y - bbox[1]), headline,
                        font=head_font, fill=INK, align="center", spacing=head_gap)
    top = max(372, y + head_h + 52)

    shot_w = min(650, W - 120)
    shot_h = round(shot.height * shot_w / shot.width)
    max_h = H - top - 64
    if shot_h > max_h:
        shot_h = max_h
        shot_w = round(shot.width * shot_h / shot.height)
    shot_img = shot.resize((shot_w, shot_h), Image.LANCZOS)
    x = (W - shot_w) // 2
    radius = 42
    border = 6

    shadow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    sd = ImageDraw.Draw(shadow)
    sd.rounded_rectangle((x - border, top - border + 18, x + shot_w + border, top + shot_h + border + 18),
                         radius=radius + border, fill=(22, 48, 94, 85))
    shadow = shadow.filter(ImageFilter.GaussianBlur(30))
    base = Image.alpha_composite(base.convert("RGBA"), shadow)

    frame = Image.new("RGBA", (shot_w + border * 2, shot_h + border * 2), (0, 0, 0, 0))
    fd = ImageDraw.Draw(frame)
    fd.rounded_rectangle((0, 0, frame.width - 1, frame.height - 1), radius=radius + border, fill=(255, 255, 255, 255))
    mask = Image.new("L", (shot_w, shot_h), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, shot_w - 1, shot_h - 1), radius=radius, fill=255)
    shot_rgba = shot_img.convert("RGBA")
    shot_rgba.putalpha(mask)
    frame.alpha_composite(shot_rgba, (border, border))
    base.alpha_composite(frame, (x - border, top - border))

    dst.parent.mkdir(parents=True, exist_ok=True)
    base.convert("RGB").save(dst, "JPEG", quality=92, optimize=True)


def compose_themes(dst, theme_dir):
    """Коллаж «Темы оформления»: три телефона с разными темами + ряд цветных кружков."""
    base = Image.new("RGB", (W, H), PAPER)
    draw = ImageDraw.Draw(base)
    eyebrow, headline = "Темы оформления", "Цвета на выбор"
    eb_font = ImageFont.truetype(FONT_SANS_BOLD, 30)
    draw.text(((W - eb_font.getlength(eyebrow)) / 2, 70), eyebrow, font=eb_font, fill=EYEBROW)
    head_font = fit_font(FONT_SERIF, headline, W - 120, 74)
    bbox = draw.multiline_textbbox((0, 0), headline, font=head_font, align="center", spacing=18)
    draw.multiline_text(((W - (bbox[2] - bbox[0])) / 2 - bbox[0], 70 + 30 + 24 - bbox[1]),
                        headline, font=head_font, fill=INK, align="center", spacing=18)

    def phone(name, cx, top, width):
        shot = Image.open(theme_dir / name).convert("RGB")
        sh = round(shot.height * width / shot.width)
        x = round(cx - width / 2)
        radius, border = 34, 5
        shadow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        ImageDraw.Draw(shadow).rounded_rectangle(
            (x - border, top - border + 14, x + width + border, top + sh + border + 14),
            radius=radius + border, fill=(22, 48, 94, 80))
        shadow = shadow.filter(ImageFilter.GaussianBlur(22))
        nonlocal base
        base = Image.alpha_composite(base.convert("RGBA"), shadow)
        frame = Image.new("RGBA", (width + border * 2, sh + border * 2), (0, 0, 0, 0))
        ImageDraw.Draw(frame).rounded_rectangle(
            (0, 0, frame.width - 1, frame.height - 1), radius=radius + border, fill=(255, 255, 255, 255))
        mask = Image.new("L", (width, sh), 0)
        ImageDraw.Draw(mask).rounded_rectangle((0, 0, width - 1, sh - 1), radius=radius, fill=255)
        img = shot.resize((width, sh), Image.LANCZOS).convert("RGBA")
        img.putalpha(mask)
        frame.alpha_composite(img, (border, border))
        base.alpha_composite(frame, (x - border, top - border))

    phone("green_light.png", 235, 560, 360)
    phone("burgundy_light.png", 845, 560, 360)
    phone("pink_light.png", 540, 372, 540)

    base = base.convert("RGB")
    draw = ImageDraw.Draw(base)
    swatches = ["#1E3A6E", "#2E7D5B", "#8E2948", "#3A3F4A", "#C8A96A", "#F1A7CC", "#1B1F2A", "#138A8A"]
    r, gap = 34, 24
    total = len(swatches) * (2 * r) + (len(swatches) - 1) * gap
    x = (W - total) // 2 + r
    y = 1595
    for c in swatches:
        draw.ellipse((x - r, y - r, x + r, y + r), fill=c, outline=(255, 255, 255), width=4)
        x += 2 * r + gap
    cap = "6 тем, тёмный режим и свой цвет"
    cap_font = ImageFont.truetype(FONT_SANS_BOLD, 32)
    draw.text(((W - cap_font.getlength(cap)) / 2, y + r + 40), cap, font=cap_font, fill=INK)

    dst.parent.mkdir(parents=True, exist_ok=True)
    base.save(dst, "JPEG", quality=92, optimize=True)


TABLET_SHOTS = [
    ("6_details.png", "Планшет · «День»", "Событие и карточка\nрядом"),
    ("2_agenda.png", "Планшет · «Список»", "Что впереди —\nодним взглядом"),
    ("3_week.png", "Планшет · «Неделя»", "Вся неделя\nна сетке часов"),
    ("4_month.png", "Планшет · «Месяц»", "Плотность дней\nвидна сразу"),
    ("11_details_trip.png", "Планшет · «Выезд»", "Адрес, маршрут\nи документы"),
    ("8_new.png", "Планшет · «Новое»", "Начните с типа"),
    ("14_search.png", "Планшет · «Поиск»", "Найдёт по человеку\nи заметке"),
    ("10_stats.png", "Планшет · «Статистика»", "Звонки и встречи\nпо людям"),
]


def compose_tablet(src, dst, eyebrow, headline):
    """Горизонтальный скриншот для планшета: 1920×1080, подпись слева, экран справа."""
    TW, TH = 1920, 1080
    base = Image.new("RGB", (TW, TH), PAPER)
    draw = ImageDraw.Draw(base)
    eb_font = ImageFont.truetype(FONT_SANS_BOLD, 30)
    draw.text((110, 300), eyebrow, font=eb_font, fill=EYEBROW)
    head_font = fit_font(FONT_SERIF, headline, 520, 76)
    draw.multiline_text((110, 360), headline, font=head_font, fill=INK, spacing=18)

    shot = Image.open(src).convert("RGB")
    sw = 1180
    sh = round(shot.height * sw / shot.width)
    max_h = TH - 220
    if sh > max_h:
        sh = max_h
        sw = round(shot.width * sh / shot.height)
    shot = shot.resize((sw, sh), Image.LANCZOS)
    x = 650 + (TW - 650 - sw) // 2
    top = (TH - sh) // 2
    radius, border = 26, 5
    shadow = Image.new("RGBA", (TW, TH), (0, 0, 0, 0))
    ImageDraw.Draw(shadow).rounded_rectangle(
        (x - border, top - border + 14, x + sw + border, top + sh + border + 14),
        radius=radius + border, fill=(22, 48, 94, 80))
    shadow = shadow.filter(ImageFilter.GaussianBlur(24))
    base = Image.alpha_composite(base.convert("RGBA"), shadow)
    frame = Image.new("RGBA", (sw + border * 2, sh + border * 2), (0, 0, 0, 0))
    ImageDraw.Draw(frame).rounded_rectangle(
        (0, 0, frame.width - 1, frame.height - 1), radius=radius + border, fill=(255, 255, 255, 255))
    mask = Image.new("L", (sw, sh), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, sw - 1, sh - 1), radius=radius, fill=255)
    shot_rgba = shot.convert("RGBA")
    shot_rgba.putalpha(mask)
    frame.alpha_composite(shot_rgba, (border, border))
    base.alpha_composite(frame, (x - border, top - border))

    dst.parent.mkdir(parents=True, exist_ok=True)
    base.convert("RGB").save(dst, "JPEG", quality=92, optimize=True)


def main():
    src_dir = Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "site/assets/img/phone"
    out_dir = ROOT / "docs/rustore/screenshots"
    for old in out_dir.glob("*"):
        if old.is_file():
            old.unlink()
    for i, (name, eyebrow, headline) in enumerate(SHOTS, 1):
        src = src_dir / name
        if not src.exists():
            raise SystemExit(f"нет снимка {src}")
        dst = out_dir / f"{i:02d}_{Path(name).stem}.jpg"
        compose(src, dst, eyebrow, headline)
        print("made", dst.relative_to(ROOT))
    themes_dst = out_dir / f"{len(SHOTS) + 1:02d}_themes.jpg"
    compose_themes(themes_dst, ROOT / "site/assets/img/themes")
    print("made", themes_dst.relative_to(ROOT))

    # Скриншоты для планшета (1920×1080): исходники — снимки tablet_land из ветки screenshots
    candidates = [
        Path(sys.argv[2]) if len(sys.argv) > 2 else None,
        Path("/tmp/opencode/datebook-shots/tablet_land"),
        ROOT / "site/assets/img/tablet_land",
    ]
    tab_src = next((p for p in candidates if p and (p / "6_details.png").exists()), None)
    if tab_src:
        out_tab = ROOT / "docs/rustore/screenshots_tablet"
        out_tab.mkdir(parents=True, exist_ok=True)
        for old in out_tab.glob("*"):
            if old.is_file():
                old.unlink()
        for i, (name, eyebrow, headline) in enumerate(TABLET_SHOTS, 1):
            src = tab_src / name
            if not src.exists():
                continue
            dst = out_tab / f"{i:02d}_{Path(name).stem}.jpg"
            compose_tablet(src, dst, eyebrow, headline)
            print("made", dst.relative_to(ROOT))
    else:
        print("пропущены скриншоты планшета: нет папки с tablet_land")


if __name__ == "__main__":
    main()
