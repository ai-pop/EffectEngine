"""Симулятор тиков: выбор эффекта/стадии → проигрыш правил BehaviorRunner поверх JSON.

Таблица событий (t, стадия, вид, текст), фильтры по виду/типу, итоговая статистика.
Не эмулирует Minecraft — показывает, «что когда стрельнёт» при наложении эффекта.
"""
from __future__ import annotations

from PySide6.QtCore import Qt
from PySide6.QtGui import QColor
from PySide6.QtWidgets import (
    QCheckBox, QComboBox, QFrame, QHBoxLayout, QLabel, QLineEdit, QPushButton,
    QTableWidget, QTableWidgetItem, QVBoxLayout, QWidget,
)

from ...core import simulate
from .. import theme
from ..icons import icon
from ..state import STATE

KIND_TITLES = {
    "enter": "вход",
    "exit": "выход",
    "periodic": "периодика",
    "instant": "моментал",
    "state": "состояние",
    "warn": "внимание",
}
KIND_COLORS = {
    "enter": theme.OKC,
    "exit": theme.MUTED,
    "periodic": "#7fd4a8",
    "instant": "#e0a0d8",
    "state": "#ffd47f",
    "warn": theme.WARN,
}


class SimulatePage(QWidget):
    def __init__(self, parent=None):
        super().__init__(parent)
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)

        # ---- верхняя панель запуска
        bar = QFrame()
        bar.setObjectName("panel")
        bl = QHBoxLayout(bar)
        bl.addWidget(QLabel("Эффект:"))
        self.combo = QComboBox()
        self.combo.setMinimumWidth(300)
        self.combo.setToolTip("Эффект для проигрыша правил BehaviorRunner поверх JSON")
        bl.addWidget(self.combo, 1)
        bl.addWidget(QLabel("Стадия:"))
        self.stage = QComboBox()
        bl.addWidget(self.stage)
        self.chain = QCheckBox("escalate-цепочка дальше")
        self.chain.setChecked(False)
        self.chain.setToolTip("chain: после конца стадии «симулировать» подъём следующей,\n"
                              "как будто эффект повторно накладывался с reapply=escalate")
        bl.addWidget(self.chain)
        run = QPushButton(icon("play", "active"), "Симулировать")
        run.setToolTip("Проиграть стадии на тиковой ленте (серверная семантика, без Minecraft)")
        run.setObjectName("primary")
        run.clicked.connect(self.run_sim)
        bl.addWidget(run)
        lay.addWidget(bar)

        # ---- фильтры
        filt = QHBoxLayout()
        self.checks = {}
        for kind, title in KIND_TITLES.items():
            cb = QCheckBox(title)
            cb.setChecked(True)
            cb.toggled.connect(self._refilter)
            self.checks[kind] = cb
            filt.addWidget(cb)
        filt.addWidget(QLabel("тип:"))
        self.tag_filter = QLineEdit()
        self.tag_filter.setPlaceholderText("фильтр по типу: sound, damage…")
        self.tag_filter.setMaximumWidth(220)
        self.tag_filter.textChanged.connect(self._refilter)
        filt.addWidget(self.tag_filter)
        filt.addStretch(1)
        lay.addLayout(filt)

        # ---- таблица событий
        self.table = QTableWidget(0, 4)
        self.table.setHorizontalHeaderLabels(["тик", "сек", "вид", "событие"])
        self.table.setColumnWidth(0, 70)
        self.table.setColumnWidth(1, 70)
        self.table.setColumnWidth(2, 90)
        lay.addWidget(self.table, 1)

        # ---- итоги
        self.summary = QLabel("запустите симуляцию")
        self.summary.setObjectName("muted")
        lay.addWidget(self.summary)

        self._rows = []
        self.combo.currentIndexChanged.connect(self._fill_stages)
        STATE.rootChanged.connect(self.reload)
        self.reload()

    # ------------------------------------------------------------------ данные

    def reload(self):
        want = self.combo.currentData()
        self.combo.blockSignals(True)
        self.combo.clear()
        self.combo.addItem("— выберите эффект —", None)
        if STATE.root:
            for entry in STATE.root.effects:
                if entry.ok:
                    label = entry.id + (f"  [{entry.pack}]" if entry.pack else "")
                    self.combo.addItem(label, entry)
        idx = 0
        if want is not None:
            for i in range(self.combo.count()):
                item = self.combo.itemData(i)
                if item is not None and want is not None and item.id == want.id:
                    idx = i
                    break
        self.combo.setCurrentIndex(idx)
        self.combo.blockSignals(False)
        self._fill_stages()

    def _fill_stages(self):
        entry = self.combo.currentData()
        self.stage.clear()
        stages = (entry.data or {}).get("stages", []) if entry else []
        for i, s in enumerate(stages):
            if isinstance(s, dict):
                self.stage.addItem(f"{i} «{s.get('name', '?')}» ({int(s.get('durationTicks', 200)) / 20:g} с)", i)
        if not self.stage.count():
            self.stage.addItem("—", 0)

    # ------------------------------------------------------------------ запуск

    def run_sim(self):
        entry = self.combo.currentData()
        self.table.setRowCount(0)
        if entry is None:
            self.summary.setText("эффект не выбран")
            return
        start = int(self.stage.currentData() or 0)
        res = simulate.simulate(entry.data, start_stage=start, chain=self.chain.isChecked())
        self._rows = res.rows
        table = self.table
        table.setRowCount(len(res.rows))
        table.setSortingEnabled(False)
        for r, row in enumerate(res.rows):
            color = QColor(KIND_COLORS.get(row.kind, theme.TEXT))
            items = [
                QTableWidgetItem(),
                QTableWidgetItem(),
                QTableWidgetItem(KIND_TITLES.get(row.kind, row.kind)),
                QTableWidgetItem(row.text),
            ]
            items[0].setData(Qt.ItemDataRole.DisplayRole, row.t)
            items[1].setData(Qt.ItemDataRole.DisplayRole, round(row.seconds, 3))
            for it in items:
                it.setForeground(color)
            items[1].setForeground(QColor(theme.MUTED))
            items[2].setToolTip(f"тип примитива: {row.tag}\n{row.text}")
            items[3].setToolTip(row.text)
            for c, it in enumerate(items):
                table.setItem(r, c, it)
        table.resizeColumnToContents(2)
        table.resizeColumnToContents(3)
        table.setSortingEnabled(True)
        table.sortItems(0, Qt.SortOrder.AscendingOrder)
        self._refilter()
        self.summary.setText(
            f"«{entry.id}» со стадии {start}: событий {res.events} · "
            f"урона всего {res.total_damage:g} HP · лечения {res.total_heal:g} HP · XP {res.total_xp} · "
            f"длина трассы {res.rows[-1].t / 20:g} с" if res.rows else "пустая трасса")

    def _refilter(self):
        tag = self.tag_filter.text().strip().lower()
        enabled = {kind for kind, cb in self.checks.items() if cb.isChecked()}
        for r, row in enumerate(self._rows):
            show = row.kind in enabled and (not tag or tag in row.tag)
            self.table.setRowHidden(r, not show)
