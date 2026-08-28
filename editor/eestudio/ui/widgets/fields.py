"""Типизированные виджеты полей схемы. Каждый виджет сигналит on_change(value) —
запись в целевой dict делает форма (forms.py), здесь чистый ввод/валидация ввода.
"""
from __future__ import annotations

import re

from PySide6.QtCore import Qt, Signal
from PySide6.QtGui import QColor
from PySide6.QtWidgets import (
    QCheckBox, QColorDialog, QComboBox, QDoubleSpinBox, QHBoxLayout, QLabel,
    QLineEdit, QPushButton, QSpinBox, QVBoxLayout, QWidget,
)

from ...core import schema
from .. import theme

ID_RE = re.compile(r"^([a-z0-9_.\-]+:)?[a-z0-9_./\-]+$")


def _looks_like_formula(text: str) -> tuple:
    """Лёгкая проверка формулы: баланс скобок + слова из белого списка + переменные/числа.
    Возвращает (ok, сообщение ПОДСКАЗКИ, а не приговора)."""
    text = text.strip()
    if not text:
        return True, ""
    if text.replace(".", "", 1).replace("-", "", 1).isdigit():
        return True, ""
    if text.count("(") != text.count(")"):
        return False, "несбалансированные скобки"
    words = set(re.findall(r"[a-zA-Z_][a-zA-Z0-9_]*", text))
    known = (set(schema.FORMULA_FUNCTIONS) | set(schema.FORMULA_CONSTANTS)
             | set(schema.FORMULA_VARIABLES))
    unknown = words - known
    if unknown:
        return False, "неизвестные имена: " + ", ".join(sorted(unknown)) + \
                      " (переменные — только в chanceFormula)"
    return True, ""


class LineField(QLineEdit):
    edited = Signal(object)

    def __init__(self, value: str, kind: str, parent=None):
        super().__init__(parent)
        self.kind = kind
        self.setText(value or "")
        self.textEdited.connect(self._emit)
        if kind == "id":
            self.setPlaceholderText("namespace:path")
        self._restyle()

    def _emit(self, text):
        self._restyle()
        self.edited.emit(text.strip())

    def _restyle(self):
        ok = True
        if self.kind == "id" and self.text().strip():
            txt = self.text().strip().lower()
            ok = bool(ID_RE.match(txt))
        self.setProperty("valid", "true" if ok else "false")
        self.style().unpolish(self)
        self.style().polish(self)


class ExprField(QLineEdit):
    edited = Signal(object)

    def __init__(self, value, parent=None):
        super().__init__(parent)
        if isinstance(value, (int, float)):
            self.setText(str(int(value)) if float(value).is_integer() else str(value))
        else:
            self.setText(str(value or ""))
        self.setPlaceholderText("число или формула: 1.5, clamp(x, 0, 1) …")
        self.textEdited.connect(self._emit)
        self._restyle()

    def value(self):
        text = self.text().strip()
        if not text:
            return 0
        try:
            return float(text) if ("." in text or "e" in text.lower()) else int(text)
        except ValueError:
            return text

    def _emit(self, _text):
        self._restyle()
        self.edited.emit(self.value())

    def _restyle(self):
        ok, hint = _looks_like_formula(self.text())
        self.setProperty("valid", "true" if ok else "false")
        self.setToolTip("" if ok else hint)
        self.style().unpolish(self)
        self.style().polish(self)


class IntField(QSpinBox):
    edited = Signal(object)

    def __init__(self, value: int, minimum: int, maximum: int, parent=None):
        super().__init__(parent)
        self.setRange(minimum, maximum)
        self.setValue(int(value))
        self.valueChanged.connect(lambda v: self.edited.emit(v))


class FloatField(QDoubleSpinBox):
    edited = Signal(object)

    def __init__(self, value: float, minimum: float, maximum: float, parent=None):
        super().__init__(parent)
        self.setRange(minimum, maximum)
        self.setDecimals(4)
        self.setSingleStep(0.1)
        self.setValue(float(value))
        self.valueChanged.connect(lambda v: self.edited.emit(v))


class BoolField(QCheckBox):
    edited = Signal(object)

    def __init__(self, value: bool, parent=None):
        super().__init__(parent)
        self.setChecked(bool(value))
        self.stateChanged.connect(lambda _s: self.edited.emit(self.isChecked()))


class ChoiceField(QComboBox):
    edited = Signal(object)

    def __init__(self, value: str, options, parent=None):
        super().__init__(parent)
        self.addItems(list(options))
        idx = self.findText(str(value))
        self.setCurrentIndex(idx if idx >= 0 else 0)
        self.currentTextChanged.connect(lambda t: self.edited.emit(t))


class ColorButton(QPushButton):
    edited = Signal(object)

    def __init__(self, value: str, parent=None):
        super().__init__("#" + (value or "ffffff").lstrip("#").upper(), parent)
        self.color = "#" + (value or "ffffff").lstrip("#")
        self.clicked.connect(self._pick)
        self._repaint()

    def _pick(self):
        c = QColorDialog.getColor(QColor(self.color), self, "Цвет")
        if c.isValid():
            self.color = "#{:02x}{:02x}{:02x}".format(c.red(), c.green(), c.blue())
            self.setText(self.color.upper())
            self._repaint()
            self.edited.emit(self.color)

    def _repaint(self):
        self.setStyleSheet(
            f"QPushButton {{ background: {self.color}; color: "
            f"{'#000' if _luma(self.color) > 0.5 else '#fff'}; "
            f"border: 1px solid {theme.BORDER}; border-radius: 5px; padding: 5px 14px; }}")


def _luma(hexcolor: str) -> float:
    h = hexcolor.lstrip("#")
    if len(h) < 6:
        return 0.0
    r, g, b = (int(h[i:i + 2], 16) / 255 for i in (0, 2, 4))
    return 0.299 * r + 0.587 * g + 0.114 * b


class ListField(QLineEdit):
    """Список через запятую → list[str]. Триггерит list[str]."""
    edited = Signal(object)

    def __init__(self, values, kind: str, parent=None):
        super().__init__(parent)
        self.kind = kind
        if isinstance(values, list):
            self.setText(", ".join(str(v) for v in values))
        else:
            self.setText(str(values or ""))
        self.setPlaceholderText("через запятую: minecraft:arrow, minecraft:spectral_arrow …")
        self.textEdited.connect(self._emit)

    def _emit(self, text: str):
        items = [v.strip() for v in text.split(",") if v.strip()]
        if self.kind == "list_id":
            bad = [v for v in items if not ID_RE.match(v.lower())]
            self.setProperty("valid", "true" if not bad else "false")
            self.setToolTip("" if not bad else "не похоже на ns:path: " + ", ".join(bad))
            self.style().unpolish(self)
            self.style().polish(self)
        self.edited.emit(items)


class DurationField(QWidget):
    """Тики на диске; ввод в тиках и секундах с синхронизацией."""
    edited = Signal(object)

    def __init__(self, ticks: int, parent=None):
        super().__init__(parent)
        ticks = 0 if ticks is None else int(ticks)
        lay = QHBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)
        self.ticks = QSpinBox()
        self.ticks.setRange(-2_000_000_000, 2_000_000_000)
        self.ticks.setValue(ticks)
        self.ticks.setSuffix(" тк")
        self.seconds = QDoubleSpinBox()
        self.seconds.setRange(-100_000_000, 100_000_000)
        self.seconds.setDecimals(1)
        self.seconds.setSuffix(" с")
        self.seconds.setValue(ticks / 20.0)
        lay.addWidget(self.seconds, 2)
        lay.addWidget(self.ticks, 3)
        self._lock = False
        self.ticks.valueChanged.connect(self._from_ticks)
        self.seconds.valueChanged.connect(self._from_seconds)

    def _from_ticks(self, v: int):
        if self._lock:
            return
        self._lock = True
        self.seconds.blockSignals(True)
        self.seconds.setValue(v / 20.0)
        self.seconds.blockSignals(False)
        self._lock = False
        self.edited.emit(v)

    def _from_seconds(self, v: float):
        if self._lock:
            return
        self._lock = True
        ticks = int(round(v * 20))
        self.ticks.blockSignals(True)
        self.ticks.setValue(ticks)
        self.ticks.blockSignals(False)
        self._lock = False
        self.edited.emit(ticks)


def build_widget(f: schema.Field, value, on_change) -> QWidget:
    """Фабрика: Field spec + текущее значение → виджет, on_change получает parsed value."""
    kind = f.kind
    if kind in ("text", "id"):
        w = LineField("" if value is None else str(value), kind)
    elif kind == "expr":
        w = ExprField(value if value is not None else f.default)
    elif kind == "int":
        lo = int(f.min_value) if f.min_value is not None else -2_000_000_000
        hi = int(f.max_value) if f.max_value is not None else 2_000_000_000
        w = IntField(value if isinstance(value, int) else (f.default or 0), lo, hi)
    elif kind == "float":
        lo = float(f.min_value) if f.min_value is not None else -1e18
        hi = float(f.max_value) if f.max_value is not None else 1e18
        w = FloatField(value if isinstance(value, (int, float)) else (f.default or 0.0), lo, hi)
    elif kind == "bool":
        w = BoolField(bool(value))
    elif kind == "choice":
        w = ChoiceField(str(value if value is not None else f.default or f.options[0]), f.options)
    elif kind == "color":
        w = ColorButton(str(value or f.default or "#ffffff"))
    elif kind in ("list_str", "list_id"):
        w = ListField(value, kind)
    elif kind == "duration":
        w = DurationField(value)
    else:
        w = LineField("" if value is None else str(value), "text")
    w.edited.connect(on_change)
    return w


def wrap_labeled(f: schema.Field, inner: QWidget) -> QWidget:
    """Виджет + подпись слева (с полями ввода в одну строку)."""
    box = QWidget()
    lay = QHBoxLayout(box)
    lay.setContentsMargins(0, 0, 0, 0)
    label = QLabel(f.label + (" *" if f.required else ""))
    label.setMinimumWidth(190)
    if f.help:
        label.setToolTip(f.help)
        inner.setToolTip(f.help)
    lay.addWidget(label)
    lay.addWidget(inner, 1)
    return box
