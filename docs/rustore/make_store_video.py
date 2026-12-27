#!/usr/bin/env python3
"""Собирает вертикальное видео 1080×1920 для карточки RuStore из скриншотов
docs/rustore/screenshots: заставка → все экраны → финальная заставка, плавные переходы.

Использование: python3 docs/rustore/make_store_video.py
Нужен ffmpeg (в PATH или переменная FFMPEG=/путь/к/ffmpeg).
"""
import os
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[2]
SHOTS = ROOT / "docs/rustore/screenshots"
ICON = ROOT / "docs/rustore/icon-512.png"
OUT = ROOT / "docs/rustore/DateBook-rustore-video.mp4"
FONT_SERIF = "/usr/share/fonts/truetype/dejavu/DejaVuSerif-Bold.ttf"
FONT_SANS = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"
FONT_SANS_BOLD = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
W, H = 1080, 1920
PAPER = (248, 247, 242)
INK = (30, 58, 110)
NAVY = (30, 58, 110)
WHITE = (248, 247, 242)


def card(path, dark, title, subtitle, small=None):
    bg = NAVY if dark else PAPER
    fg = WHITE if dark else INK
    sub = (214, 222, 238) if dark else (96, 108, 132)
    img = Image.new("RGB", (W, H), bg)
    d = ImageDraw.Draw(img)
    icon = Image.open(ICON).convert("RGBA").resize((300, 300), Image.LANCZOS)
    mask = Image.new("L", (300, 300), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, 299, 299), radius=62, fill=255)
    icon.putalpha(mask)
    img.paste(icon, (W // 2 - 150, 530), icon)
    tf = ImageFont.truetype(FONT_SERIF, 116)
    d.text(((W - tf.getlength(title)) / 2, 930), title, font=tf, fill=fg)
    sf = ImageFont.truetype(FONT_SANS, 44)
    y = 1120
    for line in subtitle.split("\n"):
        d.text(((W - sf.getlength(line)) / 2, y), line, font=sf, fill=sub)
        y += 60
    if small:
        sm = ImageFont.truetype(FONT_SANS_BOLD, 36)
        d.text(((W - sm.getlength(small)) / 2, 1660), small, font=sm, fill=(192, 57, 43) if not dark else (240, 138, 124))
    img.save(path, "JPEG", quality=93)


def main():
    ffmpeg = os.environ.get("FFMPEG") or shutil.which("ffmpeg")
    if not ffmpeg:
        raise SystemExit("ffmpeg не найден (укажите FFMPEG=/путь/к/ffmpeg)")
    files = sorted(p for p in SHOTS.glob("*.jpg"))
    if len(files) < 3:
        raise SystemExit("Сначала соберите скриншоты: python3 docs/rustore/make_store_images.py")
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        intro = tmp / "00_intro.jpg"
        outro = tmp / "99_outro.jpg"
        card(intro, True, "DateBook", "Календарь, в котором\nглавное — люди",
             "звонки · встречи · задачи · выезды")
        card(outro, False, "DateBook", "Люди, события\nи итоги — в одном дне",
             "Бесплатно в RuStore")
        clips = [intro] + files + [outro]

        dur, fade, fps = 2.8, 0.4, 24
        cmd = [ffmpeg, "-y", "-hide_banner", "-loglevel", "error"]
        for p in clips:
            cmd += ["-loop", "1", "-framerate", str(fps), "-t", str(dur), "-i", str(p)]

        parts = []
        for i in range(len(clips)):
            parts.append(f"[{i}:v]scale={W}:{H},setsar=1,fps={fps},format=yuv420p[v{i}]")
        last = "v0"
        offset = 0.0
        for i in range(1, len(clips)):
            offset += dur - fade
            out = f"x{i}" if i < len(clips) - 1 else "vout"
            parts.append(f"[{last}][v{i}]xfade=transition=fade:duration={fade}:offset={offset:.2f}[{out}]")
            last = out

        cmd += [
            "-filter_complex", ";".join(parts), "-map", "[vout]",
            "-c:v", "libx264", "-preset", "veryfast", "-crf", "22",
            "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-an", str(OUT),
        ]
        subprocess.run(cmd, check=True)
    print("made", OUT.relative_to(ROOT), OUT.stat().st_size, "bytes")


if __name__ == "__main__":
    main()
