"""Менеджер пакетов: дерево packs/* (эффекты/ассеты/данные), экспорт зипа, папка, перечитать.

Нижняя секция — прочие файлы корня (settings.json, hud.json, triggers.json и т.п.).
"""
from __future__ import annotations

from pathlib import Path

from PySide6.QtCore import Qt
from PySide6.QtWidgets import (
    QFileDialog, QFrame, QHBoxLayout, QLabel, QMessageBox, QPushButton,
    QTreeWidget, QTreeWidgetItem, QVBoxLayout, QWidget,
)

from ...core import io
from .. import theme
from ..icons import icon
from ..state import STATE

import os
import subprocess
import sys


def _open_in_os(path: Path) -> None:
    p = str(path)
    if sys.platform.startswith("win"):
        os.startfile(p)  # noqa: S606 - штатный способ открыть папку на Windows
    elif sys.platform == "darwin":
        subprocess.Popen(["open", p])
    else:
        subprocess.Popen(["xdg-open", p])


class PacksPage(QWidget):
    def __init__(self, parent=None):
        super().__init__(parent)
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)

        top = QHBoxLayout()
        head = QLabel("Пакеты (packs/)")
        head.setObjectName("title")
        top.addWidget(head, 1)
        refresh = QPushButton(icon("refresh"), "Перечитать")
        refresh.clicked.connect(lambda: STATE.rescan())
        top.addWidget(refresh)
        lay.addLayout(top)

        self.tree = QTreeWidget()
        self.tree.setHeaderLabels(["объект", "файлов", "детали"])
        self.tree.setColumnWidth(0, 420)
        lay.addWidget(self.tree, 1)

        btns = QHBoxLayout()
        self.btn_zip = QPushButton(icon("export", "active"), "Экспорт в zip…")
        self.btn_zip.setObjectName("primary")
        self.btn_zip.clicked.connect(self._export_zip)
        self.btn_open = QPushButton(icon("folder"), "Открыть папку")
        self.btn_open.clicked.connect(self._open_folder)
        btns.addWidget(self.btn_zip)
        btns.addWidget(self.btn_open)
        btns.addStretch(1)
        lay.addLayout(btns)

        STATE.rootChanged.connect(self.reload)
        self.reload()

    # ------------------------------------------------------------------ дерево

    def _selected_pack(self):
        item = self.tree.currentItem()
        if item is None:
            return None
        pack = item.data(0, Qt.ItemDataRole.UserRole)
        return pack if isinstance(pack, io.PackInfo) else None

    def reload(self):
        self.tree.clear()
        root = STATE.root
        if root is None:
            return
        root_item = QTreeWidgetItem([str(root.path), "", "корень конфига"])
        self.tree.addTopLevelItem(root_item)
        # плоские эффекты
        flat = [e for e in root.effects if not e.pack]
        flat_item = QTreeWidgetItem(["effects/ (без пакета)", str(len(flat)),
                                     "глобальный слой — совместимость со старой схемой"])
        root_item.addChild(flat_item)
        for e in flat:
            flat_item.addChild(QTreeWidgetItem([f"  {e.file.name}", "", e.rel]))
        for pack in root.packs:
            details = []
            if pack.has_effects:
                details.append("effects")
            if pack.has_assets:
                details.append("assets")
            if pack.has_data:
                details.append("data")
            item = QTreeWidgetItem([f"packs/{pack.name}", str(len(pack.files)),
                                    ", ".join(details) or "пустой"])
            item.setData(0, Qt.ItemDataRole.UserRole, pack)
            root_item.addChild(item)
            mcmeta = pack.path / "pack.mcmeta"
            if not mcmeta.exists():
                warn = QTreeWidgetItem(["  (нет pack.mcmeta)", "",
                                        "движок допишет временный (format 15) при загрузке"])
                warn.setForeground(0, theme_color(theme.WARN))
                item.addChild(warn)
            groups: dict = {}
            for rel in pack.files:
                top2 = rel.split("/")[0] if "/" in rel else "(файлы)"
                groups.setdefault(top2, []).append(rel)
            for top2, rels in sorted(groups.items()):
                sub = QTreeWidgetItem([f"  {top2}/", str(len(rels)), ""])
                item.addChild(sub)
                for rel in rels:
                    sub.addChild(QTreeWidgetItem([f"    {rel}", "", ""]))
        if root.files:
            files_item = QTreeWidgetItem(["файлы корня", str(len(root.files)), ""])
            root_item.addChild(files_item)
            for f in root.files:
                files_item.addChild(QTreeWidgetItem([f"  {f.name}", "", str(f)]))
        # авто-пакет движка — не файл на диске, а напоминание
        auto = QTreeWidgetItem(
            ["packs/_auto (создаётся движком на лету)", "—",
             "автогенерация заглушек damage_type: пустота на диске — норма"])
        auto.setForeground(0, theme_color(theme.MUTED))
        self.tree.addTopLevelItem(auto)
        self.tree.expandItem(root_item)
        for i in range(root_item.childCount()):
            self.tree.expandItem(root_item.child(i))

    # ------------------------------------------------------------------ действия

    def _export_zip(self):
        pack = self._selected_pack()
        if pack is None:
            QMessageBox.information(self, "Выбор", "Выберите пакет (строка packs/<имя>) в дереве.")
            return
        dest, _flt = QFileDialog.getSaveFileName(
            self, "Экспорт пакета", str(Path.home() / f"effectengine_pack_{pack.name}.zip"),
            "Zip-архив (*.zip)")
        if not dest:
            return
        try:
            count = io.export_pack_zip(pack, Path(dest))
        except OSError as e:
            QMessageBox.critical(self, "Ошибка экспорта", str(e))
            return
        QMessageBox.information(
            self, "Готово",
            f"Пакет «{pack.name}» экспортирован: {count} файлов →\n{dest}\n\n"
            "На сервер его кладут в config/effectengine/packs/.")
        if STATE.root:
            STATE.rescan()

    def _open_folder(self):
        pack = self._selected_pack()
        if pack is None:
            if STATE.root:
                _open_in_os(STATE.root.path)
            return
        _open_in_os(pack.path)


def theme_color(name: str):
    from PySide6.QtGui import QColor
    return QColor(name)

