#!/usr/bin/env python3
"""Собирает App Preview видео для App Store из сырых снимков iPhone (1206×2622):
886×1920 (портрет, принятое разрешение Apple для 6.3"), 24 fps, H.264, ~25 с.

Использование:
  python3 docs/appstore/make_preview_video.py <папка с 01_day.png … 09_day_dark.png> <выход.mp4>
Нужен ffmpeg (в PATH или переменная FFMPEG=/путь/к/ffmpeg).
"""
import os
import shutil
import subprocess
import sys
from pathlib import Path

W, H, FPS = 886, 1920, 24
DUR, FADE = 3.2, 0.45


def main():
    src = Path(sys.argv[1])
    out = Path(sys.argv[2])
    ffmpeg = os.environ.get("FFMPEG") or shutil.which("ffmpeg")
    if not ffmpeg:
        raise SystemExit("ffmpeg не найден (укажите FFMPEG=/путь/к/ffmpeg)")
    files = sorted(src.glob("*.png"))
    if len(files) < 3:
        raise SystemExit(f"нет снимков в {src}")
    cmd = [ffmpeg, "-y", "-hide_banner", "-loglevel", "error"]
    for p in files:
        cmd += ["-loop", "1", "-framerate", str(FPS), "-t", str(DUR), "-i", str(p)]
    parts = []
    for i in range(len(files)):
        parts.append(
            f"[{i}:v]scale={W}:{H}:force_original_aspect_ratio=increase,"
            f"crop={W}:{H},setsar=1,fps={FPS},format=yuv420p[v{i}]"
        )
    last = "v0"
    offset = 0.0
    for i in range(1, len(files)):
        offset += DUR - FADE
        label = f"x{i}" if i < len(files) - 1 else "vout"
        parts.append(f"[{last}][v{i}]xfade=transition=fade:duration={FADE}:offset={offset:.2f}[{label}]")
        last = label
    cmd += [
        "-filter_complex", ";".join(parts), "-map", "[vout]",
        "-c:v", "libx264", "-preset", "medium", "-crf", "20",
        "-pix_fmt", "yuv420p", "-movflags", "+faststart", "-an", str(out),
    ]
    subprocess.run(cmd, check=True)
    print("made", out, out.stat().st_size, "bytes")


if __name__ == "__main__":
    main()
