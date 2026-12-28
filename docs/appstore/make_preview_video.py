#!/usr/bin/env python3
"""Собирает App Preview видео для App Store из готовых финальных картинок App Store
(с подписями и рамкой): заставка → все экраны → финал, плавные переходы и спокойная музыка
(синтезируется тут же, без чужих прав).

Использование:
  python3 docs/appstore/make_preview_video.py <final/ru/iphone> ru <out.mp4>
  python3 docs/appstore/make_preview_video.py <final/en-US/iphone> en <out.mp4>
Разрешение: 886×1920 (принятое Apple для iPhone 6.3"), 24 fps, H.264 + AAC, до 30 с.
Нужен ffmpeg (в PATH или FFMPEG=/путь/к/ffmpeg).
"""
import math
import os
import shutil
import subprocess
import sys
import tempfile
import wave
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[2]
FONT_DIR = Path(__file__).resolve().parent / "fonts"
FONT_SERIF = str(FONT_DIR / "DejaVuSerif-Bold.ttf")
FONT_SANS = str(FONT_DIR / "DejaVuSans.ttf")
FONT_SANS_BOLD = str(FONT_DIR / "DejaVuSans-Bold.ttf")
ICON = ROOT / "docs/rustore/icon-512.png"

W, H, FPS = 886, 1920, 24
DUR, FADE = 2.8, 0.4
PAPER = (248, 247, 242)
INK = (30, 58, 110)
NAVY = (30, 58, 110)
WHITE = (248, 247, 242)

TEXT = {
    "ru": {
        "intro_title": "DateBook",
        "intro_sub": "Календарь, в котором\nглавное — люди",
        "intro_small": "звонки · встречи · задачи · выезды",
        "outro_sub": "Люди, события\nи итоги — в одном дне",
        "outro_small": "Бесплатно в App Store",
    },
    "en": {
        "intro_title": "DateBook",
        "intro_sub": "A calendar that\nputs people first",
        "intro_small": "calls · meetings · tasks · trips",
        "outro_sub": "People, events\nand outcomes — in one day",
        "outro_small": "Free on the App Store",
    },
}


def card(path, lang, dark):
    t = TEXT[lang]
    bg = NAVY if dark else PAPER
    fg = WHITE if dark else INK
    sub = (214, 222, 238) if dark else (96, 108, 132)
    accent = (240, 138, 124) if dark else (192, 57, 43)
    img = Image.new("RGB", (W, H), bg)
    d = ImageDraw.Draw(img)
    icon = Image.open(ICON).convert("RGBA").resize((260, 260), Image.LANCZOS)
    mask = Image.new("L", (260, 260), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, 259, 259), radius=54, fill=255)
    icon.putalpha(mask)
    img.paste(icon, (W // 2 - 130, 500), icon)
    tf = ImageFont.truetype(FONT_SERIF, 96)
    d.text(((W - tf.getlength(t["intro_title"])) / 2, 850), t["intro_title"], font=tf, fill=fg)
    sub_text = t["intro_sub"] if dark else t["outro_sub"]
    sf = ImageFont.truetype(FONT_SANS, 36)
    y = 1010
    for line in sub_text.split("\n"):
        d.text(((W - sf.getlength(line)) / 2, y), line, font=sf, fill=sub)
        y += 50
    small_text = t["intro_small"] if dark else t["outro_small"]
    sm = ImageFont.truetype(FONT_SANS_BOLD, 30)
    d.text(((W - sm.getlength(small_text)) / 2, 1680), small_text, font=sm, fill=accent)
    img.save(path, "PNG")


def make_music(path, seconds, sr=44100):
    """Спокойное арпеджио (C – G – Am – F) на мягком «пианино»; своя синтезированная музыка."""
    chords = [
        (261.63, 329.63, 392.00, 523.25),
        (196.00, 246.94, 293.66, 392.00),
        (220.00, 261.63, 329.63, 440.00),
        (174.61, 220.00, 261.63, 349.23),
    ]
    beat = 60.0 / 84.0
    chord_len = beat * 4
    notes = []
    t = 0.0
    ci = 0
    while t < seconds:
        c = chords[ci % 4]
        pattern = [c[0], c[1], c[2], c[3], c[2], c[1], c[2], c[1]]
        for i, f in enumerate(pattern):
            st = t + i * (beat / 2)
            if st < seconds:
                notes.append((st, f, 1.15, 0.16 if i % 2 == 0 else 0.105))
        notes.append((t, c[0] / 2, chord_len * 1.25, 0.085))
        notes.append((t, c[2], chord_len * 1.3, 0.04))
        t += chord_len
        ci += 1

    total = int(seconds * sr)
    buf = [0.0] * total
    two_pi = 2.0 * math.pi
    for st, f, dur, amp in notes:
        start = int(st * sr)
        n = int(min(dur, seconds - st) * sr)
        if n <= 0:
            continue
        w = two_pi * f / sr
        pad = dur > 1.5
        for i in range(n):
            tt = i / sr
            if pad:
                env = min(1.0, i / (0.08 * sr)) * min(1.0, (n - i) / (0.25 * sr))
            else:
                env = min(1.0, i / (0.01 * sr)) * math.exp(-tt * 2.4)
            x = w * i
            s = math.sin(x) + 0.25 * math.sin(2 * x) + 0.07 * math.sin(3 * x)
            buf[start + i] += amp * env * s
    peak = max(abs(x) for x in buf) or 1.0
    scale = 0.55 / peak
    fade_in = int(0.5 * sr)
    fade_out = int(1.0 * sr)
    with wave.open(str(path), "w") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sr)
        frames = bytearray()
        for i, x in enumerate(buf):
            env = 1.0
            if i < fade_in:
                env = i / fade_in
            if i > total - fade_out:
                env = min(env, (total - i) / fade_out)
            v = int(max(-1.0, min(1.0, x * scale * env)) * 32767)
            frames += int(v).to_bytes(2, "little", signed=True)
        wf.writeframes(frames)


def main():
    final_dir = Path(sys.argv[1])
    lang = sys.argv[2]
    out = Path(sys.argv[3])
    ffmpeg = os.environ.get("FFMPEG") or shutil.which("ffmpeg")
    if not ffmpeg:
        raise SystemExit("ffmpeg не найден (укажите FFMPEG=/путь/к/ffmpeg)")
    slides = sorted(final_dir.glob("*.png"))
    if len(slides) < 3:
        raise SystemExit(f"нет картинок в {final_dir}")

    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        intro = tmp / "intro.png"
        outro = tmp / "outro.png"
        music = tmp / "music.wav"
        card(intro, lang, dark=True)
        card(outro, lang, dark=False)
        clips = [intro] + slides + [outro]
        total = len(clips) * (DUR - FADE) + FADE
        make_music(music, total)

        cmd = [ffmpeg, "-y", "-hide_banner", "-loglevel", "error"]
        for p in clips:
            cmd += ["-loop", "1", "-framerate", str(FPS), "-t", str(DUR), "-i", str(p)]
        cmd += ["-i", str(music)]

        parts = []
        for i, p in enumerate(clips):
            if i == 0 or i == len(clips) - 1:
                parts.append(f"[{i}:v]scale={W}:{H},setsar=1,fps={FPS},format=yuv420p[v{i}]")
            else:
                parts.append(
                    f"[{i}:v]scale={W}:{H}:force_original_aspect_ratio=increase,"
                    f"crop={W}:{H},setsar=1,fps={FPS},format=yuv420p[v{i}]"
                )
        last = "v0"
        offset = 0.0
        for i in range(1, len(clips)):
            offset += DUR - FADE
            label = f"x{i}" if i < len(clips) - 1 else "vout"
            parts.append(f"[{last}][v{i}]xfade=transition=fade:duration={FADE}:offset={offset:.2f}[{label}]")
            last = label
        # Требования Apple к App Preview: H.264 High Profile Level 4.0, ~10–12 Мбит/с,
        # звук — стерео AAC 256 кбит/с 44.1 кГц (моно-дорожка не проходит проверку ASSET_FAILED).
        cmd += [
            "-filter_complex", ";".join(parts),
            "-map", "[vout]", "-map", f"{len(clips)}:a",
            "-c:v", "libx264", "-preset", "medium", "-profile:v", "high", "-level", "4.0",
            "-b:v", "10M", "-maxrate", "12M", "-bufsize", "24M", "-pix_fmt", "yuv420p",
            "-c:a", "aac", "-b:a", "256k", "-ac", "2", "-ar", "44100",
            "-movflags", "+faststart", "-t", f"{total:.2f}", str(out),
        ]
        out.parent.mkdir(parents=True, exist_ok=True)
        subprocess.run(cmd, check=True)
    print("made", out, out.stat().st_size, "bytes")


if __name__ == "__main__":
    main()
