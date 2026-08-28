"""SchemaForm: tuple[Field] + целевой dict → живая форма. Пишет в dict in-place,
сигналит edited() на любое изменение. Поля с default=None в режиме tri_state —
«переопределение»: галочка включает виджет, снятие убирает ключ из JSON (движок берёт свой дефолт).
"""
from __future__ import annotations

from PySide6.QtCore import Qt, Signal
from PySide6.QtWidgets import QCheckBox, QFormLayout, QHBoxLayout, QLabel, QVBoxLayout, QWidget

from ...core import schema
from . import fields as fw


class _OverrideRow(QWidget):
    """Три-стейт для условий триггера: [указать] [виджет]."""
    edited = Signal()

    def __init__(self, f: schema.Field, target: dict, engine_default, parent=None):
        super().__init__(parent)
        self.f = f
        self.target = target
        present = f.key in target
        self.check = QCheckBox(f.label)
        self.check.setChecked(bool(present))
        initial = target.get(f.key, f.default if f.default is not None else engine_default)
        if f.kind == "bool" and f.default is None:
            initial = target.get(f.key, engine_default)
        self.inner = fw.build_widget(schema.Field(f.key, f.kind, engine_default), initial,
                                     self._on_value)
        self.inner.setEnabled(bool(present))
        lay = QHBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)
        self.check.setMinimumWidth(190)
        lay.addWidget(self.check)
        lay.addWidget(self.inner, 1)
        if f.help:
            self.check.setToolTip(f.help)
        self.check.toggled.connect(self._toggle)
        if present:
            self.inner.setEnabled(True)

    def _toggle(self, on: bool):
        self.inner.setEnabled(on)
        if not on:
            self.target.pop(self.f.key, None)
        self.edited.emit()

    def _on_value(self, value):
        if self.check.isChecked():
            self.target[self.f.key] = value
            self.edited.emit()


class SchemaForm(QWidget):
    edited = Signal()

    def __init__(self, fields, target: dict, parent=None,
                 omit_defaults: bool = True, tri_state: bool = False,
                 engine_defaults: dict | None = None):
        super().__init__(parent)
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)
        lay.setSpacing(4)
        engine_defaults = engine_defaults or {}
        for f in fields:
            if tri_state and f.default is None:
                row = _OverrideRow(f, target, engine_defaults.get(f.key), self)
                row.edited.connect(self.edited)
                lay.addWidget(row)
                continue
            value = target.get(f.key, f.default)
            row_inner = fw.build_widget(f, value, self._make_sink(f, target, omit_defaults))
            if f.kind == "bool":
                row_inner.setText(f.label + (" *" if f.required else ""))
                if f.help:
                    row_inner.setToolTip(f.help)
                lay.addWidget(row_inner)
            else:
                lay.addWidget(fw.wrap_labeled(f, row_inner))

    def _make_sink(self, f: schema.Field, target: dict, omit_defaults: bool):
        def sink(value):
            if f.kind == "duration" and value is not None:
                value = int(value)
            if omit_defaults and f.default is not None and value == f.default \
                    and f.kind not in ("text", "id"):
                target.pop(f.key, None)
            else:
                target[f.key] = value
            self.edited.emit()
        return sink
