"""Главная: выбор корня конфига + дашборд здоровья (эффекты/триггеры/валидация/действия).
"""
from __future__ import annotations

from pathlib import Path

from PySide6.QtCore import Qt, Signal
from PySide6.QtWidgets import (
    QComboBox, QFileDialog, QFrame, QHBoxLayout, QLabel, QListWidget, QListWidgetItem,
    QPushButton, QSplitter, QVBoxLayout, QWidget,
)

from . import theme
from .icons import icon
from .state import STATE

from PySide6.QtGui import QColor

SEV_COLOR = {"error": QColor(theme.ERROR), "warn": QColor(theme.WARN),
             "info": QColor(theme.MUTED)}
SEV_LABEL = {"error": "ошибка", "warn": "предупр", "info": "инфо"}


class _StatCard(QFrame):
    def __init__(self, title: str, parent=None):
        super().__init__(parent)
        self.setObjectName("card")
        lay = QVBoxLayout(self)
        self.value = QLabel("—")
        self.value.setObjectName("title")
        self.cap = QLabel(title)
        self.cap.setObjectName("muted")
        lay.addWidget(self.value)
        lay.addWidget(self.cap)

    def set(self, value: str, note: str = ""):
        self.value.setText(value)
        self.cap.setText(self.cap.text().split(" · ")[0] + (f" · {note}" if note else ""))


class HomePage(QWidget):
    wizardRequested = Signal()

    def __init__(self, parent=None):
        super().__init__(parent)
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)

        head = QLabel("EffectEngine Studio")
        head.setObjectName("title")
        lay.addWidget(head)
        sub = QLabel("Конструктор пакетов эффектов для мода EffectEngine (Forge 1.20.1)")
        sub.setObjectName("muted")
        lay.addWidget(sub)

        # ---- выбор корня
        root_box = QFrame()
        root_box.setObjectName("panel")
        rl = QVBoxLayout(root_box)
        rl.addWidget(QLabel("Корень конфига (папка config/effectengine):"))
        row = QHBoxLayout()
        self.combo = QComboBox()
        self.combo.setEditable(True)
        self.combo.activated.connect(lambda _i: self._pick_from_combo())
        row.addWidget(self.combo, 1)
        browse = QPushButton("Обзор…")
        browse.clicked.connect(self._browse)
        row.addWidget(browse)
        open_btn = QPushButton("Открыть")
        open_btn.setObjectName("primary")
        open_btn.clicked.connect(lambda: self._open(self.combo.currentText().strip()))
        row.addWidget(open_btn)
        rl.addLayout(row)
        lay.addWidget(root_box)

        # ---- карточки метрик
        stats = QHBoxLayout()
        self.card_effects = _StatCard("эффектов в корне")
        self.card_triggers = _StatCard("триггер-правил")
        self.card_packs = _StatCard("пакетов")
        self.card_issues = _StatCard("ошибок валидации")
        for c in (self.card_effects, self.card_triggers, self.card_packs, self.card_issues):
            stats.addWidget(c)
        lay.addLayout(stats)

        # ---- разбивка по топ-проблемам и действиям
        split = QSplitter()
        lay.addWidget(split, 1)

        left = QFrame()
        left.setObjectName("panel")
        ll = QVBoxLayout(left)
        ll.addWidget(QLabel("Топ проблем (полный список — на вкладке «Валидация»):"))
        self.issues = QListWidget()
        ll.addWidget(self.issues, 1)
        split.addWidget(left)

        right = QFrame()
        right.setObjectName("panel")
        rr = QVBoxLayout(right)
        rr.addWidget(QLabel("Быстрые действия:"))
        wiz = QPushButton(icon("wand", "active"), "Визард нового эффекта")
        wiz.setToolTip("Готовые рецепты: DoT от оружия, рывок, щит, аура сытости")
        wiz.clicked.connect(self.wizardRequested)
        rr.addWidget(wiz)
        cap = QLabel("DoT, рывок, щит, аура сытости — готовый эффект за ~20 секунд")
        cap.setObjectName("muted")
        cap.setWordWrap(True)
        rr.addWidget(cap)
        refresh = QPushButton(icon("refresh"), "Перечитать корень с диска")
        refresh.clicked.connect(lambda: STATE.rescan())
        rr.addWidget(refresh)
        self.validation_hint = QLabel("")
        self.validation_hint.setWordWrap(True)
        self.validation_hint.setObjectName("muted")
        rr.addWidget(self.validation_hint)
        rr.addStretch(1)
        split.addWidget(right)
        split.setSizes([700, 400])

        self._low_hint = QLabel(
            "Подсказка: корень run-server — внутри проекта мода "
            "(Desktop\\projects\\MinecraftMods\\EffectEngine\\run-server\\config\\effectengine)")
        self._low_hint.setObjectName("muted")
        lay.addWidget(self._low_hint)

        self._fill_combo()
        STATE.rootChanged.connect(self.reload)
        self.reload()

    # ------------------------------------------------------------------ корень

    def _fill_combo(self):
        self.combo.blockSignals(True)
        self.combo.clear()
        for c in STATE.candidates():
            self.combo.addItem(c)
        self.combo.blockSignals(False)

    def _pick_from_combo(self):
        text = self.combo.currentText().strip()
        if text:
            self._open(text)

    def _browse(self):
        start = self.combo.currentText().strip() or str(Path.home())
        path = QFileDialog.getExistingDirectory(self, "Папка config/effectengine", start)
        if path:
            self._open(path)

    def _open(self, path: str):
        if not path or not Path(path).is_dir():
            self.validation_hint.setText(f"папка не найдена: {path}")
            return
        STATE.set_root(path)
        self._fill_combo()
        self.combo.setEditText(str(STATE.root.path))

    # ------------------------------------------------------------------ дашборд

    def reload(self):
        self.issues.clear()
        root = STATE.root
        if root is None:
            self.card_effects.set("—")
            self.card_triggers.set("—")
            self.card_packs.set("—")
            self.card_issues.set("—", "корень не открыт")
            self.validation_hint.setText("Откройте корень конфига кнопкой сверху.")
            return
        self.card_effects.set(str(sum(1 for e in root.effects if e.ok)),
                              "всего файлов " + str(len(root.effects)))
        trig_count = len((root.triggers or {}).get("triggers", [])) if root.triggers else 0
        self.card_triggers.set(str(trig_count),
                               "triggers.json " + ("" if root.triggers is not None else "отсутствует"))
        self.card_packs.set(str(len(root.packs)))
        errors = sum(1 for i in STATE.issues if i.severity == "error")
        warns = sum(1 for i in STATE.issues if i.severity == "warn")
        self.card_issues.set(str(errors), f"warn {warns}, info {len(STATE.issues) - errors - warns}")
        self.card_issues.value.setStyleSheet(
            f"color: {theme.ERROR if errors else (theme.WARN if warns else theme.OKC)};")
        shown = 0
        for issue in STATE.issues:
            if shown >= 12:
                self.issues.addItem(QListWidgetItem(f"… и ещё {len(STATE.issues) - shown}"))
                break
            item = QListWidgetItem(f"[{SEV_LABEL[issue.severity]}] {issue.where}: {issue.message}")
            item.setForeground(SEV_COLOR[issue.severity])
            self.issues.addItem(item)
            shown += 1
        if not STATE.issues:
            self.issues.addItem("проблем не найдено — корень здоров")
        if errors:
            self.validation_hint.setText(f"{errors} критичных: игра НЕ наложит такие эффекты. "
                                         "Смотрите вкладку «Валидация».")
        else:
            self.validation_hint.setText("Критичных ошибок нет. Можно работать.")
        if root.path:
            try:
                self.combo.setEditText(str(root.path))
            except RuntimeError:
                pass
