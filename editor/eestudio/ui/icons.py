"""Векторные иконки приложения: линейные 16px-иконки в стиле lucide/feather.

Рендерятся из SVG-строк в QIcon через QSvgRenderer -> QPixmap, цвет подменяется
шаблонной строкой, так что одна иконка имеет muted/normal/accent-варианты.
Никаких эмодзи и внешних файлов.
"""
from __future__ import annotations

from PySide6.QtCore import QRectF
from PySide6.QtGui import QColor, QIcon, QPainter, QPixmap
from PySide6.QtSvg import QSvgRenderer

# stroke-контур, 24x24 viewBox, currentColor
_PATHS = {
    "home": "M3 10.5 12 3l9 7.5M5 9.5V21h5v-6h4v6h5V9.5",
    "wand": "M15 4V2m0 20v-2m8-9h2M2 15h2m14.36 5.36 1.42 1.42M4.22 6.22l1.42 1.42"
            "M19.78 6.22l-1.42 1.42M6.64 20.36l-1.42 1.42M6 15l3-3 3 3-3 3z",
    "flask": "M9 3h6M10 3v6.34L4.3 19a2 2 0 0 0 1.79 2.9h11.82a2 2 0 0 0 1.8-2.9L14 9.34V3"
             "M8.5 14h7",
    "bolt": "M13 2 4 14h6l-1 8 9-12h-6z",
    "activity": "M3 12h4l3 8 4-16 3 8h4",
    "box": "M21 8.5v7a2 2 0 0 1-1 1.73l-7 4a2 2 0 0 1-2 0l-7-4A2 2 0 0 1 3 15.5v-7A2 2 0 0 1 4 6.77"
           "l7-4a2 2 0 0 1 2 0l7 4a2 2 0 0 1 1 1.73zM3.3 7 12 12l8.7-5M12 22V12",
    "shield": "M12 2 4 5.5v5.6c0 5 3.4 9.7 8 10.9 4.6-1.2 8-5.9 8-10.9V5.5zM9 12l2 2 4-4.5",
    "plus": "M12 5v14M5 12h14",
    "minus": "M5 12h14",
    "copy": "M9 9h11v11H9zM5 15V4h11" ,
    "up": "M12 19V5m-6 6 6-6 6 6",
    "down": "M12 5v14m-6-6 6 6 6-6",
    "close": "M6 6l12 12M18 6 6 18",
    "save": "M5 3h12l4 4v14H5zM8 3v5h8V3M8 21v-7h8v7",
    "folder": "M3 4h6l2 3h10v13H3z",
    "search": "M11 4a7 7 0 1 0 7 7 7 7 0 0 0-7-7zM21 21l-4.3-4.3",
    "refresh": "M21 12a9 9 0 1 1-2.64-6.36M21 3v6h-6",
    "settings": "M12 15a3 3 0 1 0 3-3 3 3 0 0 0-3 3z"
                "M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09a1.65 1.65 0 0 0-1-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09a1.65 1.65 0 0 0 1.51-1 1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33h0a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82v0a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z",
    "play": "M6 4.5 20 12 6 19.5z",
    "export": "M12 3v12m-6-6 6 6 6-6M4 21h16",
    "file": "M14 3H6v18h12V7zM14 3v4h4",
}

_colors = {
    "default": "#9da7b3",
    "active": "#dfe1e5",
    "accent": "#6ba1ff",
    "danger": "#f75464",
    "muted": "#6b7280",
}


def _svg_markup(name: str, color: str) -> bytes:
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" '
        f'stroke="{color}" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">'
        f'<path d="{_PATHS[name]}"/></svg>'
    ).encode("utf-8")


def icon(name: str, variant: str = "default", size: int = 16) -> QIcon:
    color = _colors.get(variant, _colors["default"])
    renderer = QSvgRenderer(_svg_markup(name, color))
    pm = QPixmap(size, size)
    pm.fill(QColor(0, 0, 0, 0))
    painter = QPainter(pm)
    renderer.render(painter, QRectF(0.5, 0.5, size - 1, size - 1))
    painter.end()
    return QIcon(pm)


def tinted(name: str, hex_color: str, size: int = 16) -> QIcon:
    """Иконка произвольного цвета (для подписей статусов)."""
    renderer = QSvgRenderer(_svg_markup(name, hex_color))
    pm = QPixmap(size, size)
    pm.fill(QColor(0, 0, 0, 0))
    painter = QPainter(pm)
    renderer.render(painter, QRectF(0.5, 0.5, size - 1, size - 1))
    painter.end()
    return QIcon(pm)
