"""Карточка примитива + вертикальный стек карточек + диалог каталога 35 примитивов.
"""
from __future__ import annotations

from PySide6.QtCore import Qt, Signal
from PySide6.QtWidgets import (
    QDialog, QDialogButtonBox, QFrame, QHBoxLayout, QLabel, QLineEdit, QPushButton,
    QTreeWidget, QTreeWidgetItem, QVBoxLayout, QWidget,
)

from ...core import schema
from .. import theme
from .forms import SchemaForm
from ..icons import icon

# то, что движок реально исполняет в on_enter/on_expire:
_ON_ENTER_OK = set(schema.INSTANT_TYPES) | {"particles", "sound", "vanilla_effect", "apply_effect"}


class BehaviorCard(QFrame):
    changed = Signal()
    removeRequested = Signal(object)
    moveRequested = Signal(object, int)      # card, delta

    def __init__(self, data: dict, list_kind: str, parent=None):
        super().__init__(parent)
        self.setObjectName("card")
        self.data = data
        self.list_kind = list_kind          # behaviors / onEnter / onExpire
        type_name = str(data.get("type", "?"))
        self.spec = schema.BEHAVIORS.get(type_name)

        lay = QVBoxLayout(self)
        lay.setContentsMargins(8, 6, 8, 8)
        lay.setSpacing(4)

        head = QHBoxLayout()
        title = self.spec.title if self.spec else f"НЕИЗВЕСТНЫЙ ТИП «{type_name}»"
        name = QLabel(f"<b>{title}</b> <span style='color:{theme.MUTED}'>[{type_name}]</span>")
        head.addWidget(name, 1)
        if self.spec:
            badge = QLabel(self.spec.when)
            badge_style = {"тик": "badgeTick", "моментал": "badgeInstant"}.get(
                self.spec.when.split()[0].split("/")[0], "badgeState")
            badge.setObjectName(badge_style)
            head.addWidget(badge)
        self.btn_up = QPushButton(icon("up"), "")
        self.btn_down = QPushButton(icon("down"), "")
        self.btn_del = QPushButton(icon("close", "danger"), "")
        for b in (self.btn_up, self.btn_down, self.btn_del):
            b.setObjectName("iconBtn")
            b.setFixedSize(26, 26)
        self.btn_up.setToolTip("Выше")
        self.btn_down.setToolTip("Ниже")
        self.btn_del.setToolTip("Удалить примитив")
        self.btn_del.setObjectName("danger")
        self.btn_up.clicked.connect(lambda: self.moveRequested.emit(self, -1))
        self.btn_down.clicked.connect(lambda: self.moveRequested.emit(self, +1))
        self.btn_del.clicked.connect(lambda: self.removeRequested.emit(self))
        head.addWidget(self.btn_up)
        head.addWidget(self.btn_down)
        head.addWidget(self.btn_del)
        lay.addLayout(head)

        self.body = QWidget()
        body_lay = QVBoxLayout(self.body)
        body_lay.setContentsMargins(0, 0, 0, 0)
        if self.spec:
            form = SchemaForm(self.spec.fields, self.data, self)
            form.edited.connect(self.changed)
            body_lay.addWidget(form)
        else:
            note = QLabel("Движок предупредит в логе и пропустит этот примитив. "
                          "Джейсон редактируется напрямую (вкладка «JSON эффекта»).")
            note.setObjectName("muted")
            note.setWordWrap(True)
            body_lay.addWidget(note)
        known = set()
        if self.spec:
            known = {f.key for f in self.spec.fields} | {"type"}
        extra = [k for k in self.data if k not in known]
        if extra:
            lab = QLabel("доп. ключи (сохраняются): " + ", ".join(extra))
            lab.setObjectName("muted")
            body_lay.addWidget(lab)
        if list_kind in ("onEnter", "onExpire") and self.spec \
                and type_name not in _ON_ENTER_OK:
            warn = QLabel(f"Внимание: в {list_kind} не исполняется (только в behaviors) — "
                          "движок пропустит молча.")
            warn.setStyleSheet(f"color: {theme.WARN};")
            warn.setWordWrap(True)
            body_lay.addWidget(warn)
        lay.addWidget(self.body)
        self._collapsed = False
        self.btn_collapse = QPushButton(icon("minus" if not self._collapsed else "plus"), "")
        self.btn_collapse.setObjectName("iconBtn")
        self.btn_collapse.setFixedSize(26, 26)
        self.btn_collapse.clicked.connect(self._toggle)
        head.insertWidget(0, self.btn_collapse)

    def _toggle(self):
        self._collapsed = not self._collapsed
        self.body.setVisible(not self._collapsed)
        self.btn_collapse.setIcon(icon("plus" if self._collapsed else "minus"))


class CatalogDialog(QDialog):
    """Диалог выбора примитива: группы, поиск, описание."""
    chosen = Signal(str)

    def __init__(self, parent=None):
        super().__init__(parent)
        self.setWindowTitle("Добавить примитив")
        self.resize(640, 460)
        lay = QVBoxLayout(self)
        self.search = QLineEdit()
        self.search.setPlaceholderText("поиск по названию/типу…")
        self.search.textChanged.connect(self._refilter)
        lay.addWidget(self.search)
        self.tree = QTreeWidget()
        self.tree.setHeaderHidden(True)
        lay.addWidget(self.tree, 1)
        self.doc = QLabel("")
        self.doc.setObjectName("muted")
        self.doc.setWordWrap(True)
        self.doc.setMinimumHeight(48)
        lay.addWidget(self.doc)
        buttons = QDialogButtonBox(QDialogButtonBox.StandardButton.Ok
                                   | QDialogButtonBox.StandardButton.Cancel)
        buttons.accepted.connect(self._accept)
        buttons.rejected.connect(self.reject)
        lay.addWidget(buttons)
        for group in schema.GROUPS:
            gitem = QTreeWidgetItem([group])
            gitem.setFlags(gitem.flags() & ~Qt.ItemFlag.ItemIsSelectable)
            self.tree.addTopLevelItem(gitem)
            for spec in sorted((s for s in schema.BEHAVIORS.values() if s.group == group),
                               key=lambda s: s.title):
                item = QTreeWidgetItem([f"{spec.title}  [{spec.type}]"])
                item.setData(0, Qt.ItemDataRole.UserRole, spec.type)
                gitem.addChild(item)
            gitem.setExpanded(True)
        self.tree.currentItemChanged.connect(self._show_doc)
        self.tree.itemDoubleClicked.connect(lambda *_: self._accept())

    def _refilter(self, text: str):
        text = text.strip().lower()
        for gi in range(self.tree.topLevelItemCount()):
            gitem = self.tree.topLevelItem(gi)
            visible = 0
            for ci in range(gitem.childCount()):
                item = gitem.child(ci)
                show = not text or text in item.text(0).lower()
                item.setHidden(not show)
                visible += show
            gitem.setHidden(visible == 0)

    def _show_doc(self, item, _prev=None):
        spec = self._spec_of(item)
        self.doc.setText((spec.doc + "  ·  когда: " + spec.when) if spec else "")

    def _spec_of(self, item):
        if not item:
            return None
        type_name = item.data(0, Qt.ItemDataRole.UserRole)
        return schema.BEHAVIORS.get(type_name) if type_name else None

    def _accept(self):
        spec = self._spec_of(self.tree.currentItem())
        if spec:
            self.chosen.emit(spec.type)
            self.accept()


class BehaviorStack(QWidget):
    """Вертикальный стек карточек примитивов поверх целевого JSON-списка."""
    changed = Signal()
    addRequested = Signal(object)     # list_kind
    TARGET_TITLES = {"behaviors": "всё время стадии",
                     "onEnter": "моментально при входе", "onExpire": "моментально при спаде"}

    def __init__(self, data_list: list, list_kind: str, parent=None):
        super().__init__(parent)
        self.data_list = data_list
        self.list_kind = list_kind
        self._lay = QVBoxLayout(self)
        self._lay.setContentsMargins(0, 0, 0, 0)
        self._lay.setSpacing(6)
        self.rebuild()

    def rebuild(self):
        while self._lay.count():
            item = self._lay.takeAt(0)
            if item.widget():
                item.widget().deleteLater()
        for raw in self.data_list:
            if not isinstance(raw, dict):
                continue
            card = BehaviorCard(raw, self.list_kind, self)
            card.changed.connect(self.changed)
            card.removeRequested.connect(self._remove)
            card.moveRequested.connect(self._move)
            self._lay.addWidget(card)
        add = QPushButton(icon("plus"), f"Добавить примитив ({self.TARGET_TITLES[self.list_kind]})")
        add.clicked.connect(lambda: self.addRequested.emit(self.list_kind))
        self._lay.addWidget(add)
        self._lay.addStretch(1)

    def _remove(self, card: BehaviorCard):
        if card.data in self.data_list:
            self.data_list.remove(card.data)
        self.rebuild()
        self.changed.emit()

    def _move(self, card: BehaviorCard, delta: int):
        idx = self.data_list.index(card.data)
        new = idx + delta
        if 0 <= new < len(self.data_list):
            self.data_list[idx], self.data_list[new] = self.data_list[new], self.data_list[idx]
        self.rebuild()
        self.changed.emit()
