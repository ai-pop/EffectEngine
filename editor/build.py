#!/usr/bin/env python3
"""Сборка self-contained exe (PyInstaller, onefile+windowed).

Запуск:  python build.py
Результат: dist/EffectEngineStudio.exe (+ лог сборки в build/).
"""
from __future__ import annotations

import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent
NAME = "EffectEngineStudio"


def _ensure_icon() -> Path | None:
    png = ROOT / "art" / "icon_256.png"
    ico = ROOT / "art" / "icon.ico"
    if ico.exists():
        return ico
    if not png.exists():
        return None
    try:
        from PySide6.QtGui import QPixmap
        from PySide6.QtWidgets import QApplication
        app = QApplication([])
        pm = QPixmap(str(png))
        if not pm.isNull() and pm.save(str(ico), "ICO"):
            print(f"[build] icon.ico создан из {png.name} через Qt")
            app.quit()
            return ico
    except Exception as e:  # noqa: BLE001
        print(f"[build] Qt-конвертация иконки не удалась: {e}")
    try:
        from PIL import Image  # type: ignore
        im = Image.open(png)
        im.save(ico, sizes=[(256, 256), (48, 48), (32, 32), (16, 16)])
        print("[build] icon.ico создан через Pillow")
        return ico
    except Exception as e:  # noqa: BLE001
        print(f"[build] иконка пропущена: {e}")
        return None


def main() -> int:
    try:
        import PyInstaller  # noqa: F401
        import PySide6  # noqa: F401
    except ImportError:
        print("[build] ставлю PyInstaller…")
        subprocess.check_call([sys.executable, "-m", "pip", "install", "pyinstaller"])

    icon = _ensure_icon()
    args = [
        sys.executable, "-m", "PyInstaller",
        "--noconfirm", "--clean",
        "--onefile", "--windowed",
        "--name", NAME,
        "--paths", str(ROOT),
    ]
    if icon:
        args += ["--icon", str(icon)]
    args += [str(ROOT / "eestudio" / "__main__.py")]

    print("[build] " + " ".join(args))
    proc = subprocess.run(args, cwd=ROOT)
    if proc.returncode != 0:
        return proc.returncode

    exe = ROOT / "dist" / f"{NAME}.exe"
    if not exe.exists():
        print("[build] exe НЕ появился — смотри лог выше")
        return 1
    size_mb = exe.stat().st_size / 1024 / 1024
    print(f"[build] ГОТОВО: {exe}  ({size_mb:.1f} MB)")
    # нежные артефакты сборки выносим
    for junk in ("build", f"{NAME}.spec"):
        p = ROOT / junk
        if p.exists():
            shutil.rmtree(p, ignore_errors=True) if p.is_dir() else p.unlink()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
