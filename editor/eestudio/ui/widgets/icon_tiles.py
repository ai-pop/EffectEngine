"""Превью иконок эффекта и стадий: base + авто-подбор <stem>_<n>.png из assets пакетов.
"""
from __future__ import annotations

from pathlib import Path

from PySide6.QtCore import Qt
from PySide6.QtGui import QPixmap
from PySide6.QtWidgets import QFrame, QHBoxLayout, QLabel, QVBoxLayout, QWidget

from ...core.io import Root, find_asset, stage_icon_location
from .. import theme

TILE = 48


class _Tile(QFrame):
    def __init__(self, caption: str, parent=None):
        super().__init__(parent)
        self.setObjectName("card")
        lay = QVBoxLayout(self)
        lay.setContentsMargins(6, 4, 6, 4)
        lay.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.pix = QLabel("—")
        self.pix.setFixedSize(TILE, TILE)
        self.pix.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.pix.setStyleSheet(f"border: 1px dashed {theme.BORDER}; color: {theme.MUTED};")
        self.cap = QLabel(caption)
        self.cap.setObjectName("muted")
        self.cap.setAlignment(Qt.AlignmentFlag.AlignCenter)
        self.cap.setWordWrap(True)
        self.cap.setMaximumWidth(110)
        lay.addWidget(self.pix)
        lay.addWidget(self.cap)

    def set_image(self, path: Path | None):
        if path and Path(path).exists():
            pm = QPixmap(str(path))
            if not pm.isNull():
                scaled = pm.scaled(TILE, TILE, Qt.AspectRatioMode.KeepAspectRatio,
                                   Qt.TransformationMode.FastTransformation)
                self.pix.setPixmap(scaled)
                self.pix.setStyleSheet(f"border: 1px solid {theme.BORDER};")
                return True
        self.pix.setPixmap(QPixmap())
        self.pix.setText("—")
        self.pix.setStyleSheet(f"border: 1px dashed {theme.BORDER}; color: {theme.MUTED};")
        return False


class IconPreview(QWidget):
    """Строка тайлов: базовая иконка + иконка каждой стадии (своя или авто)."""

    def __init__(self, parent=None):
        super().__init__(parent)
        self.lay = QHBoxLayout(self)
        self.lay.setContentsMargins(0, 0, 0, 0)
        self.lay.addStretch(1)

    def refresh(self, root: Root | None, effect: dict) -> None:
        while self.lay.count():
            item = self.lay.takeAt(0)
            if item.widget():
                item.widget().deleteLater()
        if root is None or not isinstance(effect, dict):
            self.lay.addStretch(1)
            return
        eff_id = str(effect.get("id", "?"))
        base_icon = str(effect.get("icon") or "")
        if not base_icon:
            base_icon = f"effectengine:textures/mob_effect/{eff_id}.png"
        tile = _Tile("базовая")
        tile.set_image(find_asset(root, base_icon))
        self.lay.addWidget(tile)
        stages = effect.get("stages", []) or []
        for i, stage in enumerate(stages):
            if not isinstance(stage, dict):
                continue
            custom = str(stage.get("icon") or "")
            location = custom or stage_icon_location(eff_id, base_icon, i)
            caption = f"стадия {i} «{stage.get('name', '?')}»"
            if not custom:
                caption += " (авто)"
            tile = _Tile(caption)
            tile.set_image(find_asset(root, location))
            self.lay.addWidget(tile)
        self.lay.addStretch(1)
