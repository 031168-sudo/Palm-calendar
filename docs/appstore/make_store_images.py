#!/usr/bin/env python3
"""Собирает картинки для App Store из сырых снимков симулятора: фон, подпись, рамка телефона.
Использование: python3 docs/appstore/make_store_images.py <raw_dir> <final_dir>
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

FONT_DIR = Path(__file__).resolve().parent / "fonts"
FONT_SERIF = str(FONT_DIR / "DejaVuSerif-Bold.ttf")
FONT_SANS = str(FONT_DIR / "DejaVuSans.ttf")
FONT_SANS_BOLD = str(FONT_DIR / "DejaVuSans-Bold.ttf")

CAPTIONS = {
    "ru": {
        "01_day": ("Вид «День»", "Весь день\nкак на ладони"),
        "02_list": ("Вид «Список»", "Что впереди —\nодним взглядом"),
        "03_week": ("Вид «Неделя»", "Вся неделя\nна сетке часов"),
        "04_month": ("Вид «Месяц»", "Плотность дней\nвидна сразу"),
        "05_details": ("Карточка события", "Всё о событии\nв одном окне"),
        "06_new": ("Новое событие", "Начните с типа"),
        "07_stats": ("Статистика", "Звонки и встречи\nпо людям"),
        "08_search": ("Поиск", "Найдёт по человеку\nи заметке"),
        "09_day_dark": ("Тёмная тема", "Тот же день\nв тёмной теме"),
    },
    "en": {
        "01_day": ("Day view", "The whole day\nat a glance"),
        "02_list": ("List view", "What’s ahead,\nat a glance"),
        "03_week": ("Week view", "The whole week\non an hourly grid"),
        "04_month": ("Month view", "See how busy\nevery day is"),
        "05_details": ("Event card", "Everything about\nan event in one place"),
        "06_new": ("New event", "Start with the type"),
        "07_stats": ("Stats", "Calls and meetings,\nper person"),
        "08_search": ("Search", "Finds by person,\nnote and outcome"),
        "09_day_dark": ("Dark theme", "The same day,\nin the dark"),
    },
}

PAPER = (248, 247, 242)
INK = (30, 58, 110)
EYEBROW = (192, 57, 43)
DARK_BG = (14, 19, 32)
DARK_INK = (241, 239, 233)
DARK_EYEBROW = (240, 138, 124)


def fit_font(path, text, max_width, start, min_size=24):
    size = start
    while size > min_size:
        f = ImageFont.truetype(path, size)
        w = max(f.getlength(line) for line in text.split("\n"))
        if w <= max_width:
            return f
        size -= 2
    return ImageFont.truetype(path, min_size)


def compose(src, dst, eyebrow, headline, dark, kind):
    shot = Image.open(src).convert("RGB")
    if kind == "iphone":
        W, H = 1206, 2622
        margin_top = 86
        eb_size = 32
        head_size = 86
        head_gap = 22
        shot_w = 978
        shot_top = 372
        radius = 58
        border = 8
    else:
        W, H = 2064, 2752
        margin_top = 118
        eb_size = 40
        head_size = 108
        head_gap = 28
        shot_w = 1664
        shot_top = 468
        radius = 50
        border = 10

    bg = DARK_BG if dark else PAPER
    ink = DARK_INK if dark else INK
    eb_color = DARK_EYEBROW if dark else EYEBROW
    base = Image.new("RGB", (W, H), bg)
    draw = ImageDraw.Draw(base)

    eb_font = ImageFont.truetype(FONT_SANS_BOLD, eb_size)
    eb_w = eb_font.getlength(eyebrow)
    draw.text(((W - eb_w) / 2, margin_top), eyebrow, font=eb_font, fill=eb_color)

    head_font = fit_font(FONT_SERIF, headline, W - 140, head_size)
    bbox = draw.multiline_textbbox((0, 0), headline, font=head_font, align="center", spacing=head_gap)
    head_h = bbox[3] - bbox[1]
    y = margin_top + eb_size + 26
    draw.multiline_text(((W - (bbox[2] - bbox[0])) / 2 - bbox[0], y - bbox[1]), headline,
                        font=head_font, fill=ink, align="center", spacing=head_gap)
    # если заголовок занял больше места — сдвигаем снимок ниже
    min_top = y + head_h + 52
    top = max(shot_top, min_top)

    shot_w = min(shot_w, W - 120)
    shot_h = round(shot.height * shot_w / shot.width)
    max_h = H - top - 64
    if shot_h > max_h:
        shot_h = max_h
        shot_w = round(shot.width * shot_h / shot.height)
    shot_img = shot.resize((shot_w, shot_h), Image.LANCZOS)
    x = (W - shot_w) // 2

    # тень
    shadow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    sd = ImageDraw.Draw(shadow)
    shadow_color = (0, 0, 0, 190) if dark else (22, 48, 94, 85)
    sd.rounded_rectangle((x - border, top - border + 20, x + shot_w + border, top + shot_h + border + 20),
                         radius=radius + border, fill=shadow_color)
    shadow = shadow.filter(ImageFilter.GaussianBlur(34 if kind == "iphone" else 44))
    base = Image.alpha_composite(base.convert("RGBA"), shadow)

    # рамка + скруглённые углы
    frame = Image.new("RGBA", (shot_w + border * 2, shot_h + border * 2), (0, 0, 0, 0))
    fd = ImageDraw.Draw(frame)
    frame_color = (42, 54, 80, 255) if dark else (255, 255, 255, 255)
    fd.rounded_rectangle((0, 0, frame.width - 1, frame.height - 1), radius=radius + border, fill=frame_color)
    mask = Image.new("L", (shot_w, shot_h), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, shot_w - 1, shot_h - 1), radius=radius, fill=255)
    shot_rgba = shot_img.convert("RGBA")
    shot_rgba.putalpha(mask)
    frame.alpha_composite(shot_rgba, (border, border))
    base.alpha_composite(frame, (x - border, top - border))

    out = base.convert("RGB")
    dst.parent.mkdir(parents=True, exist_ok=True)
    out.save(dst, "PNG", optimize=True)


THEME_CAPTIONS = {
    "ru": ("Темы оформления", "Цвета на выбор", "6 тем, тёмный режим и свой цвет"),
    "en": ("Colour themes", "Pick your colours", "6 themes, dark mode and your own colour"),
}


def compose_themes(folder, dst, lang, kind):
    """10-й скриншот: коллаж тем оформления (3 экрана + цветные кружки)."""
    eyebrow, headline, caption = THEME_CAPTIONS[lang]
    if kind == "iphone":
        W, H = 1206, 2622
        margin_top, eb_size, head_size = 86, 32, 86
        center_w, center_top = 760, 380
        side_w, side_top, side_x = 520, 560, (60, 626)
        sw_r, sw_gap, sw_y, cap_size, cap_y = 42, 26, 2220, 38, 2315
    else:
        W, H = 2064, 2752
        margin_top, eb_size, head_size = 118, 40, 108
        center_w, center_top = 1200, 430
        side_w, side_top, side_x = 760, 650, (70, 1234)
        sw_r, sw_gap, sw_y, cap_size, cap_y = 55, 35, 2290, 50, 2400

    base = Image.new("RGB", (W, H), PAPER)
    draw = ImageDraw.Draw(base)
    eb_font = ImageFont.truetype(FONT_SANS_BOLD, eb_size)
    draw.text(((W - eb_font.getlength(eyebrow)) / 2, margin_top), eyebrow, font=eb_font, fill=EYEBROW)
    head_font = fit_font(FONT_SERIF, headline, W - 140, head_size)
    bbox = draw.multiline_textbbox((0, 0), headline, font=head_font, align="center")
    draw.multiline_text(((W - (bbox[2] - bbox[0])) / 2 - bbox[0], margin_top + eb_size + 26 - bbox[1]),
                        headline, font=head_font, fill=INK, align="center")

    def shot(name, cx, top, width, radius):
        nonlocal base
        p = folder / name
        if not p.exists():
            raise SystemExit(f"нет снимка темы {p}")
        img0 = Image.open(p).convert("RGB")
        sh = round(img0.height * width / img0.width)
        x = round(cx - width / 2)
        shadow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
        ImageDraw.Draw(shadow).rounded_rectangle(
            (x - 6, top - 6 + 18, x + width + 6, top + sh + 6 + 18),
            radius=radius + 6, fill=(22, 48, 94, 85))
        shadow = shadow.filter(ImageFilter.GaussianBlur(28 if kind == "iphone" else 40))
        base = Image.alpha_composite(base.convert("RGBA"), shadow)
        frame = Image.new("RGBA", (width + 12, sh + 12), (0, 0, 0, 0))
        ImageDraw.Draw(frame).rounded_rectangle(
            (0, 0, frame.width - 1, frame.height - 1), radius=radius + 6, fill=(255, 255, 255, 255))
        mask = Image.new("L", (width, sh), 0)
        ImageDraw.Draw(mask).rounded_rectangle((0, 0, width - 1, sh - 1), radius=radius, fill=255)
        img = img0.resize((width, sh), Image.LANCZOS).convert("RGBA")
        img.putalpha(mask)
        frame.alpha_composite(img, (6, 6))
        base.alpha_composite(frame, (x - 6, top - 6))

    shot("theme_green.png", side_x[0] + side_w / 2, side_top, side_w, 40 if kind == "iphone" else 34)
    shot("theme_burgundy.png", side_x[1] + side_w / 2, side_top, side_w, 40 if kind == "iphone" else 34)
    shot("theme_pink.png", W / 2, center_top, center_w, 50 if kind == "iphone" else 42)

    base = base.convert("RGB")
    draw = ImageDraw.Draw(base)
    swatches = ["#1E3A6E", "#2E7D5B", "#8E2948", "#3A3F4A", "#C8A96A", "#F1A7CC", "#1B1F2A", "#138A8A"]
    total = len(swatches) * (2 * sw_r) + (len(swatches) - 1) * sw_gap
    x = (W - total) // 2 + sw_r
    for c in swatches:
        draw.ellipse((x - sw_r, sw_y - sw_r, x + sw_r, sw_y + sw_r), fill=c,
                     outline=(255, 255, 255), width=5 if kind == "iphone" else 7)
        x += 2 * sw_r + sw_gap
    cap_font = ImageFont.truetype(FONT_SANS_BOLD, cap_size)
    draw.text(((W - cap_font.getlength(caption)) / 2, cap_y), caption, font=cap_font, fill=INK)

    dst.parent.mkdir(parents=True, exist_ok=True)
    base.save(dst, "PNG", optimize=True)


def main():
    raw = Path(sys.argv[1])
    final = Path(sys.argv[2])
    for lang in ("ru", "en"):
        # В App Store Connect английская локаль называется en-US
        loc = "en-US" if lang == "en" else lang
        for kind in ("iphone", "ipad"):
            folder = raw / lang / kind
            if not folder.exists():
                continue
            for src in sorted(folder.glob("*.png")):
                key = src.stem
                if key not in CAPTIONS[lang]:
                    continue
                eyebrow, headline = CAPTIONS[lang][key]
                compose(src, final / loc / kind / (key + ".png"), eyebrow, headline,
                        dark=(key == "09_day_dark"), kind=kind)
                print("made", final / loc / kind / (key + ".png"))
            if (folder / "theme_pink.png").exists():
                dst = final / loc / kind / "10_themes.png"
                compose_themes(folder, dst, lang, kind)
                print("made", dst)


if __name__ == "__main__":
    main()
