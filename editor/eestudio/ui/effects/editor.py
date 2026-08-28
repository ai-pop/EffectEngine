"""Редактор эффектов: список ↔ карточка эффекта (поля, стадии, стеки примитивов,
иконки, живой JSON). Работает на глубокой копии данных; сохранение — в исходный файл.
"""
from __future__ import annotations

import copy
from pathlib import Path

from PySide6.QtCore import Qt, Signal
from PySide6.QtWidgets import (
    QComboBox, QFrame, QHBoxLayout, QInputDialog, QLabel, QLineEdit, QListWidget,
    QListWidgetItem, QMessageBox, QPushButton, QScrollArea, QSplitter, QTabWidget,
    QVBoxLayout, QWidget,
)

from ...core import io, schema
from ..icons import icon
from ..state import STATE
from ..widgets.behavior_list import BehaviorStack, CatalogDialog
from ..widgets.fields import DurationField
from ..widgets.forms import SchemaForm
from ..widgets.icon_tiles import IconPreview
from ..widgets.json_view import JsonView


def _scroll(inner: QWidget) -> QScrollArea:
    sc = QScrollArea()
    sc.setWidgetResizable(True)
    sc.setFrameShape(QScrollArea.Shape.NoFrame)
    sc.setWidget(inner)
    return sc


def _section(title: str, inner: QWidget) -> QFrame:
    box = QFrame()
    box.setObjectName("panel")
    lay = QVBoxLayout(box)
    lay.setContentsMargins(12, 10, 12, 12)
    lay.setSpacing(6)
    cap = QLabel(title)
    cap.setObjectName("h2")
    lay.addWidget(cap)
    lay.addWidget(inner)
    return box


def _labeled(label_text: str, inner: QWidget, min_w: int = 150, stretch: int = 1) -> QWidget:
    w = QWidget()
    lay = QHBoxLayout(w)
    lay.setContentsMargins(0, 0, 0, 0)
    lab = QLabel(label_text)
    lab.setMinimumWidth(min_w)
    lay.addWidget(lab)
    lay.addWidget(inner, stretch)
    return w


class EffectListPanel(QWidget):
    openRequested = Signal(object)    # EffectEntry
    newRequested = Signal()

    def __init__(self, parent=None):
        super().__init__(parent)
        lay = QVBoxLayout(self)
        lay.setContentsMargins(6, 6, 6, 6)
        lay.setSpacing(6)
        self.search = QLineEdit()
        self.search.setPlaceholderText("Поиск эффекта…")
        self.search.textChanged.connect(self._refilter)
        lay.addWidget(self.search)
        self.list = QListWidget()
        self.list.currentItemChanged.connect(
            lambda cur, _p: cur and self.openRequested.emit(cur.data(Qt.ItemDataRole.UserRole)))
        lay.addWidget(self.list, 1)
        new = QPushButton(icon("wand"), "Создать через визард…")
        new.clicked.connect(self.newRequested)
        lay.addWidget(new)

    def refresh(self):
        current_id = self.list.currentItem().text() if self.list.currentItem() else None
        self.list.clear()
        if not STATE.root:
            return
        for entry in STATE.root.effects:
            label = entry.id + (f"  [{entry.pack}]" if entry.pack else "")
            if entry.error:
                label += "  [ошибка]"
            item = QListWidgetItem(label)
            item.setData(Qt.ItemDataRole.UserRole, entry)
            if entry.error:
                item.setToolTip(entry.error)
            self.list.addItem(item)
            if current_id and entry.id == current_id.split("  [")[0]:
                self.list.setCurrentItem(item)
        self._refilter(self.search.text())

    def _refilter(self, text: str):
        text = text.strip().lower()
        for i in range(self.list.count()):
            item = self.list.item(i)
            item.setHidden(bool(text) and text not in item.text().lower())


class StageEditor(QWidget):
    changed = Signal()

    def __init__(self, stage: dict, on_stage_ops, parent=None):
        super().__init__(parent)
        self.stage = stage
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)
        lay.setSpacing(6)

        top = QHBoxLayout()
        top.setSpacing(8)
        self.name = QLineEdit(str(stage.get("name", "")))
        self.name.setMaximumWidth(170)
        self.name.textEdited.connect(self._set_name)
        top.addWidget(_labeled("Имя", self.name, min_w=36, stretch=0))
        self.duration = DurationField(stage.get("durationTicks", 200))
        self.duration.edited.connect(self._set_duration)
        top.addWidget(_labeled("Длительность", self.duration, min_w=90), 1)
        self.icon = QLineEdit(str(stage.get("icon", "")))
        self.icon.setPlaceholderText("авто: <базовая>_<n>.png")
        self.icon.textEdited.connect(self._set_icon)
        top.addWidget(_labeled("Иконка", self.icon, min_w=52), 1)
        up = QPushButton(icon("up"), "")
        down = QPushButton(icon("down"), "")
        for btn in (up, down):
            btn.setObjectName("iconBtn")
            btn.setFixedSize(26, 26)
        up.setToolTip("Стадию выше")
        down.setToolTip("Стадию ниже")
        up.clicked.connect(lambda: on_stage_ops("up"))
        down.clicked.connect(lambda: on_stage_ops("down"))
        top.addWidget(up)
        top.addWidget(down)
        lay.addLayout(top)

        self.tabs = QTabWidget()
        for kind, title in (("behaviors", "Примитивы (всё время)"),
                            ("onEnter", "При входе в стадию"),
                            ("onExpire", "При спаде стадии")):
            target = stage.setdefault(kind, [])
            stack = BehaviorStack(target, kind)
            stack.changed.connect(self._edited)
            stack.addRequested.connect(self._add_behavior)
            self.tabs.addTab(_scroll(stack), title)
        lay.addWidget(self.tabs, 1)

    def _set_name(self, text: str):
        self.stage["name"] = text.strip() or "stage"
        self._edited()

    def _set_duration(self, ticks: int):
        self.stage["durationTicks"] = max(1, int(ticks))
        self._edited()

    def _set_icon(self, text: str):
        text = text.strip()
        if text:
            self.stage["icon"] = text
        else:
            self.stage.pop("icon", None)
        self._edited()

    def _add_behavior(self, kind: str):
        dlg = CatalogDialog(self)
        dlg.chosen.connect(lambda t: self._append_behavior(kind, t))
        dlg.exec()

    def _append_behavior(self, kind: str, type_name: str):
        new = {"type": type_name}
        self.stage.setdefault(kind, []).append(new)
        self._edited(rebuild=True)

    def _edited(self, rebuild: bool = False):
        self.changed.emit()
        if rebuild:
            parent = self.parent()
            while parent and not isinstance(parent, EffectEditorPage):
                parent = parent.parent()
            if parent:
                parent.reload_stage_tabs()


class EffectEditorPage(QWidget):
    saved = Signal()
    wizardRequested = Signal()

    def __init__(self, parent=None):
        super().__init__(parent)
        self.entry = None
        self.doc = None              # глубокая копия редактируемого эффекта
        self.dirty = False
        lay = QVBoxLayout(self)
        lay.setContentsMargins(10, 8, 10, 0)
        lay.setSpacing(8)

        top = QHBoxLayout()
        self.head = QLabel("Выберите эффект слева")
        self.head.setObjectName("title")
        top.addWidget(self.head, 1)
        self.file_label = QLabel("")
        self.file_label.setObjectName("muted")
        top.addWidget(self.file_label)
        self.btn_save = QPushButton(icon("save", "active"), "Сохранить")
        self.btn_save.setToolTip("Сохранить (Ctrl+S)")
        self.btn_save.setObjectName("primary")
        self.btn_save.clicked.connect(self.save)
        top.addWidget(self.btn_save)
        lay.addLayout(top)

        self.container = QWidget()
        self.container_lay = QVBoxLayout(self.container)
        self.container_lay.setContentsMargins(0, 0, 4, 0)
        self.container_lay.setSpacing(8)

        self.icons = IconPreview()
        self.json = JsonView()

        self.splitter = QSplitter(Qt.Orientation.Vertical)
        self.splitter.setChildrenCollapsible(False)
        self.splitter.addWidget(_scroll(self.container))
        self.splitter.addWidget(self._bottom_panel())
        self.splitter.setSizes([640, 260])
        lay.addWidget(self.splitter, 1)

        self._placeholder()
        STATE.rootChanged.connect(self._on_root_changed)

    def _bottom_panel(self) -> QWidget:
        wrap = QWidget()
        bl = QVBoxLayout(wrap)
        bl.setContentsMargins(0, 0, 0, 6)
        bl.setSpacing(6)
        row = QHBoxLayout()
        row.setSpacing(8)
        icons_box = QFrame()
        icons_box.setObjectName("panel")
        ib = QVBoxLayout(icons_box)
        ib.setContentsMargins(10, 8, 10, 8)
        cap1 = QLabel("Иконки")
        cap1.setObjectName("h2")
        ib.addWidget(cap1)
        sub = QLabel("основная + стадии (автопоиск <иконка>_<n>.png в assets пакетов)")
        sub.setObjectName("muted")
        ib.addWidget(sub)
        ib.addWidget(self.icons, 1)
        row.addWidget(icons_box, 3)
        json_box = QFrame()
        json_box.setObjectName("panel")
        jb = QVBoxLayout(json_box)
        jb.setContentsMargins(10, 8, 10, 8)
        cap2 = QLabel("Черновик JSON (только чтение)")
        cap2.setObjectName("h2")
        jb.addWidget(cap2)
        jb.addWidget(self.json, 1)
        row.addWidget(json_box, 2)
        bl.addLayout(row, 1)
        return wrap

    # ------------------------------------------------------------------ документ

    def _placeholder(self):
        self._clear_container()
        lab = QLabel("Выберите эффект из списка слева или создайте новый через визарды.")
        lab.setObjectName("muted")
        self.container_lay.addWidget(lab)

    def _clear_container(self):
        while self.container_lay.count():
            item = self.container_lay.takeAt(0)
            if item.widget():
                item.widget().deleteLater()

    def open_entry(self, entry):
        if entry.error:
            QMessageBox.warning(self, "Файл не читается",
                                f"{entry.rel}\n\nОшибка JSON: {entry.error}")
            return
        self.entry = entry
        self.doc = copy.deepcopy(entry.data)
        self.doc["stages"] = [io.canonicalize_stage(s) for s in self.doc.get("stages", [])]
        self.dirty = False
        self._build()

    def new_effect(self, data: dict, rel_hint: str = ""):
        self.entry = None
        self.doc = data
        self.doc["stages"] = [io.canonicalize_stage(s) for s in self.doc.get("stages", [])]
        self.dirty = True
        self._build()

    def _build(self):
        self._clear_container()
        eff = self.doc
        self.head.setText(f"Эффект «{eff.get('id', '?')}»" + (" — изменён" if self.dirty else ""))
        self.file_label.setText(self.entry.rel if self.entry else "новый файл")

        form = SchemaForm(schema.EFFECT_FIELDS, eff, self)
        form.edited.connect(self._edited)
        self.container_lay.addWidget(_section("Параметры эффекта", form))

        sub = QHBoxLayout()
        sub.setSpacing(8)
        for key, fields, title in (("reapply", schema.REAPPLY_FIELDS, "Повторное наложение"),
                                   ("immunity", schema.IMMUNITY_FIELDS, "Окно иммунитета")):
            target = eff.setdefault(key, {})
            sf = SchemaForm(fields, target, self)
            sf.edited.connect(self._edited)
            sub.addWidget(_section(title, sf))
        self.container_lay.addLayout(sub)

        stage_bar = QHBoxLayout()
        stage_bar.setSpacing(6)
        cap = QLabel("Стадия")
        cap.setObjectName("h2")
        stage_bar.addWidget(cap)
        self.stage_combo = QComboBox()
        self.stage_combo.setMinimumWidth(240)
        self._fill_stage_combo()
        self.stage_combo.currentIndexChanged.connect(self._build_stage)
        stage_bar.addWidget(self.stage_combo)
        add_s = QPushButton(icon("plus"), "Добавить")
        dup_s = QPushButton(icon("copy"), "Дублировать")
        del_s = QPushButton(icon("minus"), "Удалить")
        add_s.clicked.connect(self._add_stage)
        del_s.clicked.connect(self._del_stage)
        dup_s.clicked.connect(self._dup_stage)
        stage_bar.addWidget(add_s)
        stage_bar.addWidget(dup_s)
        stage_bar.addWidget(del_s)
        stage_bar.addStretch(1)
        self.container_lay.addLayout(stage_bar)
        self.stage_holder = QVBoxLayout()
        self.stage_holder.setSpacing(0)
        self.container_lay.addLayout(self.stage_holder, 1)
        self._build_stage(self.stage_combo.currentIndex())
        self.container_lay.addStretch(1)

        self.icons.refresh(STATE.root, self.doc)
        self.json.show_data(self.doc)

    def _fill_stage_combo(self):
        self.stage_combo.blockSignals(True)
        self.stage_combo.clear()
        stages = self.doc.get("stages", [])
        for i, s in enumerate(stages):
            dur = s.get("durationTicks", 0) / 20
            self.stage_combo.addItem(f"{i}: «{s.get('name', '?')}» ({dur:g} с)")
        self.stage_combo.blockSignals(False)

    def _build_stage(self, index: int):
        while self.stage_holder.count():
            item = self.stage_holder.takeAt(0)
            if item.widget():
                item.widget().deleteLater()
        stages = self.doc.get("stages", [])
        if not stages:
            self.stage_holder.addWidget(QLabel("Стадий нет — добавьте хотя бы одну."))
            return
        index = min(max(0, index), len(stages) - 1)
        editor = StageEditor(stages[index], self._stage_move)
        editor.changed.connect(self._edited)
        self.stage_holder.addWidget(_section(f"Стадия {index}", editor))

    def _stage_move(self, op: str):
        idx = self.stage_combo.currentIndex()
        stages = self.doc.get("stages", [])
        if op == "up" and idx > 0:
            stages[idx - 1], stages[idx] = stages[idx], stages[idx - 1]
            target = idx - 1
        elif op == "down" and idx < len(stages) - 1:
            stages[idx + 1], stages[idx] = stages[idx], stages[idx + 1]
            target = idx + 1
        else:
            return
        self._fill_stage_combo()
        self.stage_combo.setCurrentIndex(target)
        self._build_stage(target)
        self._edited(rebuild=True)

    def reload_stage_tabs(self):
        idx = self.stage_combo.currentIndex()
        self._build()
        self.stage_combo.setCurrentIndex(idx)

    def _add_stage(self):
        stages = self.doc.setdefault("stages", [])
        stages.append({"name": f"stage_{len(stages)}", "durationTicks": 200,
                       "behaviors": [], "onEnter": [], "onExpire": []})
        self._fill_stage_combo()
        self.stage_combo.setCurrentIndex(len(stages) - 1)
        self._edited()

    def _dup_stage(self):
        idx = self.stage_combo.currentIndex()
        stages = self.doc.get("stages", [])
        if stages:
            stages.insert(idx + 1, copy.deepcopy(stages[idx]))
            self._fill_stage_combo()
            self.stage_combo.setCurrentIndex(idx + 1)
            self._edited()

    def _del_stage(self):
        stages = self.doc.get("stages", [])
        if len(stages) <= 1:
            QMessageBox.information(self, "Нельзя", "У эффекта должна быть хотя бы одна стадия.")
            return
        idx = self.stage_combo.currentIndex()
        del stages[idx]
        self._fill_stage_combo()
        self.stage_combo.setCurrentIndex(max(0, idx - 1))
        self._edited()

    def _edited(self, rebuild: bool = False):
        self.dirty = True
        self.head.setText(f"Эффект «{self.doc.get('id', '?')}» — изменён")
        self.icons.refresh(STATE.root, self.doc)
        self.json.show_data(self.doc)

    # ------------------------------------------------------------------ сохранение

    def save(self):
        if self.doc is None:
            return
        doc = copy.deepcopy(self.doc)
        for key in ("reapply", "immunity"):
            if key in doc and not doc[key]:
                del doc[key]
        for stage in doc.get("stages", []):
            for kind in ("behaviors", "onEnter", "onExpire"):
                if kind in stage and not stage[kind]:
                    del stage[kind]
        if self.entry:
            io.save_json(self.entry.file, doc)
        else:
            eff_id = str(doc.get("id", "")).strip().lower()
            if not eff_id:
                eff_id, ok = QInputDialog.getText(self, "ID эффекта", "id ([a-z0-9_]+):")
                eff_id = eff_id.strip().lower()
                if not ok or not eff_id:
                    return
                doc["id"] = eff_id
            if STATE.root is None:
                QMessageBox.warning(self, "Нет корня", "Сначала откройте корень конфига на главной.")
                return
            options = ["effects (плоская папка)"] + [f"pack {p.name}" for p in STATE.root.packs]
            choice, ok = QInputDialog.getItem(self, "Куда сохранить", "Папка назначения:",
                                              options, 0, False)
            if not ok:
                return
            if choice.startswith("pack "):
                pack = choice[5:]
                path = STATE.root.path / "packs" / pack / "effects" / f"{eff_id}.json"
            else:
                path = STATE.root.path / "effects" / f"{eff_id}.json"
            if path.exists():
                ask = QMessageBox.question(self, "Перезаписать?",
                                           f"{path.name} уже существует. Перезаписать?")
                if ask != QMessageBox.StandardButton.Yes:
                    return
            io.save_json(path, doc)
        self.dirty = False
        STATE.rescan()
        self.saved.emit()

    def _on_root_changed(self):
        if self.entry:
            want = self.entry.id
            for e in (STATE.root.effects if STATE.root else []):
                if e.id == want:
                    self.entry = e
                    if not self.dirty:
                        self.open_entry(e)
                    return
