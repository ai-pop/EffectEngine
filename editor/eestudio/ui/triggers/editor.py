"""Редактор triggers.json: таблица правил слева, форма справа (шансы по броне,
фильтры, условия с три-стейтом), живой JSON текущего правила.
"""
from __future__ import annotations

import copy
from pathlib import Path

from PySide6.QtCore import Qt
from PySide6.QtWidgets import (
    QComboBox, QDialog, QDialogButtonBox, QDoubleSpinBox, QFormLayout, QFrame,
    QHBoxLayout, QLabel, QLineEdit, QMessageBox, QPushButton, QScrollArea, QSplitter,
    QTableWidget, QTableWidgetItem, QVBoxLayout, QWidget,
)

from ...core import io, schema
from ..state import STATE
from ..widgets.forms import SchemaForm
from ..widgets.json_view import JsonView
from ..icons import icon

_ENGINE_DEFAULTS = {
    "minDamage": 0.0, "maxDamage": 999999.0, "requireDirectHit": True,
    "requireTargetAlive": True, "targetHealthBelow": 1e9, "targetHealthAbove": 0.0,
    "attackerHealthBelow": 1e9, "pollTicks": 20,
}


def _scroll(inner) -> QScrollArea:
    sc = QScrollArea()
    sc.setWidgetResizable(True)
    sc.setWidget(inner)
    return sc


class _ChanceByArmor(QWidget):
    """Мини-редактор chanceByArmor: класс -> шанс."""
    def __init__(self, parent=None):
        super().__init__(parent)
        self.table = QTableWidget(0, 3)
        self.table.setHorizontalHeaderLabels(["класс брони", "шанс 0..1", ""])
        self.table.horizontalHeader().setStretchLastSection(False)
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)
        lay.addWidget(self.table)
        add = QPushButton("+ класс брони")
        add.clicked.connect(lambda: self.add_row("", 0.2))
        lay.addWidget(add)

    def add_row(self, cls: str, chance: float):
        row = self.table.rowCount()
        self.table.insertRow(row)
        name = QLineEdit(cls)
        self.table.setCellWidget(row, 0, name)
        spin = QDoubleSpinBox()
        spin.setRange(0, 1)
        spin.setDecimals(3)
        spin.setSingleStep(0.05)
        spin.setValue(chance)
        self.table.setCellWidget(row, 1, spin)
        rm = QPushButton(icon("close", "danger"), "")
        rm.setObjectName("danger")
        rm.setFixedSize(26, 26)
        rm.clicked.connect(lambda _c, r=row: self._remove_row(rm))
        self.table.setCellWidget(row, 2, rm)

    def _remove_row(self, btn):
        for r in range(self.table.rowCount()):
            if self.table.cellWidget(r, 2) is btn:
                self.table.removeRow(r)
                return

    def value(self) -> dict:
        out = {}
        for r in range(self.table.rowCount()):
            name = self.table.cellWidget(r, 0).text().strip().lower()
            if name:
                out[name] = round(self.table.cellWidget(r, 1).value(), 4)
        return out

    def set_value(self, data: dict | None):
        self.table.setRowCount(0)
        for cls, v in (data or {}).items():
            try:
                self.add_row(str(cls), float(v))
            except (TypeError, ValueError):
                self.add_row(str(cls), 0.0)


class TriggersPage(QWidget):
    def __init__(self, parent=None):
        super().__init__(parent)
        self.doc = None
        self.current = -1
        self.dirty = False
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)

        top = QHBoxLayout()
        self.head = QLabel("Триггеры (triggers.json)")
        self.head.setObjectName("title")
        top.addWidget(self.head, 1)
        self.file_label = QLabel("")
        self.file_label.setObjectName("muted")
        top.addWidget(self.file_label)
        save = QPushButton(icon("save", "active"), "Сохранить")
        save.setToolTip("Сохранить (Ctrl+S)")
        save.setObjectName("primary")
        save.clicked.connect(self.save)
        top.addWidget(save)
        lay.addLayout(top)

        splitter = QSplitter()
        lay.addWidget(splitter, 1)

        left = QWidget()
        ll = QVBoxLayout(left)
        ll.setContentsMargins(0, 0, 0, 0)
        self.table = QTableWidget(0, 4)
        self.table.setHorizontalHeaderLabels(["Правило", "Событие", "Эффект", "Вкл"])
        self.table.setSelectionBehavior(QTableWidget.SelectionBehavior.SelectRows)
        self.table.itemSelectionChanged.connect(self._select_row)
        ll.addWidget(self.table, 1)
        row = QHBoxLayout()
        for ic, tip, slot in (("plus", "Новое правило", self._add),
                              ("copy", "Дублировать", self._dup),
                              ("minus", "Удалить", self._rm),
                              ("up", "Выше", lambda: self._move(-1)),
                              ("down", "Ниже", lambda: self._move(+1))):
            b = QPushButton(icon(ic), "")
            b.setObjectName("iconBtn")
            b.setFixedSize(28, 28)
            b.setToolTip(tip)
            b.clicked.connect(slot)
            row.addWidget(b)
        row.addStretch(1)
        ll.addLayout(row)
        splitter.addWidget(left)

        right = QWidget()
        rl = QVBoxLayout(right)
        rl.setContentsMargins(0, 0, 0, 0)
        self.form_container = QWidget()
        self.form_lay = QVBoxLayout(self.form_container)
        rl.addWidget(_scroll(self.form_container), 3)
        self.json = JsonView()
        rl.addWidget(self.json, 2)
        splitter.addWidget(right)
        splitter.setSizes([420, 900])

        STATE.rootChanged.connect(self.reload)
        self.reload()

    # --------------------------------------------------------------- данные

    def reload(self):
        if STATE.root and STATE.root.triggers is not None:
            self.doc = STATE.root.triggers
            self.file_label.setText(str(STATE.root.triggers_file))
        else:
            self.doc = {"triggers": []}
            self.file_label.setText("triggers.json отсутствует — будет создан при сохранении")
            if STATE.root and STATE.root.triggers_error:
                self.file_label.setText("Ошибка triggers.json: " + STATE.root.triggers_error)
        self.doc.setdefault("triggers", [])
        self._refill_table()
        if self.doc["triggers"]:
            self.table.selectRow(min(self.current, len(self.doc["triggers"]) - 1)
                                 if self.current >= 0 else 0)
        self.dirty = False

    def _rules(self) -> list:
        return self.doc.setdefault("triggers", [])

    def _refill_table(self):
        self.table.setRowCount(0)
        for trig in self._rules():
            if not isinstance(trig, dict):
                continue
            r = self.table.rowCount()
            self.table.insertRow(r)
            for col, text in enumerate((str(trig.get("name", f"rule_{r}")),
                                        str(trig.get("on", "?")),
                                        str(trig.get("applies", "?")),
                                        "да" if trig.get("enabled", True) else "нет")):
                self.table.setItem(r, col, QTableWidgetItem(text))

    def _select_row(self):
        rows = self.table.selectionModel().selectedRows()
        if not rows:
            return
        self.current = rows[0].row()
        self._build_form()

    # --------------------------------------------------------------- форма

    def _rule(self):
        rules = self._rules()
        if 0 <= self.current < len(rules):
            return rules[self.current]
        return None

    def _build_form(self):
        while self.form_lay.count():
            item = self.form_lay.takeAt(0)
            if item.widget():
                item.widget().deleteLater()
            elif item.layout():
                pass
        trig = self._rule()
        if trig is None:
            self.form_lay.addWidget(QLabel("Выберите правило в таблице слева или добавьте новое."))
            return
        io_tr = io.canonicalize_trigger(trig)
        self._rules()[self.current] = io_trig = trig

        main = SchemaForm(schema.TRIGGER_FIELDS, trig, self.form_container)
        main.edited.connect(self._edited)
        box = QFrame()
        box.setObjectName("panel")
        bl = QVBoxLayout(box)
        cap = QLabel("Правило")
        cap.setObjectName("h2")
        bl.addWidget(cap)
        bl.addWidget(main)
        self.form_lay.addWidget(box)

        chance_box = QFrame()
        chance_box.setObjectName("panel")
        cl = QVBoxLayout(chance_box)
        cap_c = QLabel("Шанс по классу брони (пусто = только chance/формула)")
        cap_c.setObjectName("h2")
        cl.addWidget(cap_c)
        self.chances = _ChanceByArmor()
        self.chances.set_value(trig.get("chanceByArmor"))
        for r in range(self.chances.table.rowCount()):
            self.chances.table.cellWidget(r, 0).textEdited.connect(lambda *_: self._edited())
            self.chances.table.cellWidget(r, 1).valueChanged.connect(lambda *_: self._edited())
        self.chances.table.cellChanged.connect(lambda *_: self._edited())
        cl.addWidget(self.chances)
        self.form_lay.addWidget(chance_box)

        fl = QHBoxLayout()
        for key, title in (("attackerFilter", "Кто бьёт (attacker)"),
                           ("targetFilter", "Кому накладывается (target)")):
            target = trig.setdefault(key, {"players": True, "mobs": True, "npcs": True})
            sf = SchemaForm(schema.FILTER_FIELDS, target, self.form_container)
            sf.edited.connect(self._edited)
            box = QFrame()
            box.setObjectName("panel")
            b2 = QVBoxLayout(box)
            cap_f = QLabel(title)
            cap_f.setObjectName("h2")
            b2.addWidget(cap_f)
            b2.addWidget(sf)
            fl.addWidget(box)
        self.form_lay.addLayout(fl)

        cond_box = QFrame()
        cond_box.setObjectName("panel")
        cl2 = QVBoxLayout(cond_box)
        cap_k = QLabel("Условия — галочка = переопределить дефолт движка")
        cap_k.setObjectName("h2")
        cl2.addWidget(cap_k)
        cond_target = trig.setdefault("conditions", {})
        cond = SchemaForm(schema.CONDITION_FIELDS, cond_target, self.form_container,
                          tri_state=True, engine_defaults=_ENGINE_DEFAULTS)
        cond.edited.connect(self._edited)
        cl2.addWidget(cond)
        self.form_lay.addWidget(cond_box)
        self.form_lay.addStretch(1)
        self.json.show_data(trig)

    def _edited(self):
        trig = self._rule()
        if trig is None:
            return
        chances = self.chances.value()
        if chances:
            trig["chanceByArmor"] = chances
        else:
            trig.pop("chanceByArmor", None)
        self.dirty = True
        self.head.setText("Триггеры — изменён")
        self.json.show_data(trig)
        r = self.current
        if 0 <= r < self.table.rowCount():
            for col, text in enumerate((str(trig.get("name", f"rule_{r}")),
                                        str(trig.get("on", "?")),
                                        str(trig.get("applies", "?")),
                                        "да" if trig.get("enabled", True) else "нет")):
                self.table.item(r, col).setText(text)

    # --------------------------------------------------------------- строки

    def _add(self):
        ids = STATE.root.effect_ids if STATE.root else []
        self._rules().append({"name": f"rule_{len(self._rules())}", "on": "melee_hit",
                              "applies": ids[0] if ids else "", "chance": 0.2,
                              "enabled": True})
        self._refill_table()
        self.table.selectRow(len(self._rules()) - 1)
        self._edited()

    def _dup(self):
        trig = self._rule()
        if trig is None:
            return
        self._rules().insert(self.current + 1, copy.deepcopy(trig))
        self._rules()[self.current + 1]["name"] = str(trig.get("name", "rule")) + "_copy"
        self._refill_table()
        self.table.selectRow(self.current + 1)
        self._edited()

    def _rm(self):
        if self.current < 0:
            return
        del self._rules()[self.current]
        self.current -= 1
        self._refill_table()
        if self._rules():
            self.table.selectRow(max(0, self.current))
        self._edited()

    def _move(self, delta: int):
        rules = self._rules()
        idx = self.current
        new = idx + delta
        if 0 <= idx < len(rules) and 0 <= new < len(rules):
            rules[idx], rules[new] = rules[new], rules[idx]
        self.current = new
        self._refill_table()
        self.table.selectRow(new)
        self._edited()

    # --------------------------------------------------------------- сохранение

    def save(self):
        if STATE.root is None:
            QMessageBox.warning(self, "Нет корня", "Сначала откройте корень конфига на главной.")
            return
        path = STATE.root.triggers_file or (STATE.root.path / "triggers.json")
        io.save_json(path, self.doc)
        self.dirty = False
        self.head.setText("Триггеры")
        STATE.rescan()
