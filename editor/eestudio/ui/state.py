"""Состояние приложения: текущий корень конфига и шина перезагрузки."""
from __future__ import annotations

from pathlib import Path

from PySide6.QtCore import QObject, Signal
from PySide6.QtCore import QSettings

from ..core import io
from ..core.validate import validate_root


class AppState(QObject):
    rootChanged = Signal()

    DEFAULT_CANDIDATES = [
        r"C:\Users\user\Desktop\projects\MinecraftMods\EffectEngine\run-server\config\effectengine",
        r"C:\Users\user\AppData\Roaming\.minecraft\versions\test_08\config\effectengine",
    ]

    def __init__(self):
        super().__init__()
        self.settings = QSettings("GardenXas", "EffectEngineStudio")
        self.root: io.Root | None = None
        self.issues: list = []

    @property
    def root_path(self) -> str:
        return self.settings.value("root_path", "")

    def candidates(self) -> list:
        out = []
        if self.root_path:
            out.append(self.root_path)
        out.extend(self.DEFAULT_CANDIDATES)
        recent = self.settings.value("recent_roots", "") or ""
        out.extend(p for p in recent.split("|") if p)
        seen, result = set(), []
        for c in out:
            if c and c not in seen and Path(c).exists():
                seen.add(c)
                result.append(c)
        return result

    def set_root(self, path: str, remember: bool = True) -> None:
        self.root = io.scan_root(Path(path)) if path else None
        self.issues = validate_root(self.root) if self.root else []
        if remember and path:
            self.settings.setValue("root_path", path)
            recent = [path] + [p for p in (self.settings.value("recent_roots", "") or "").split("|")
                               if p and p != path]
            self.settings.setValue("recent_roots", "|".join(recent[:6]))
        self.rootChanged.emit()

    def rescan(self) -> None:
        if self.root:
            self.set_root(str(self.root.path), remember=False)


STATE = AppState()
