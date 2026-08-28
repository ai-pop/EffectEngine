"""Живой JSON-просмотр (read-only) — автор видит, что реально уйдёт на диск."""
from __future__ import annotations

import json

from PySide6.QtGui import QFont, QGuiApplication
from PySide6.QtWidgets import QHBoxLayout, QPlainTextEdit, QPushButton, QVBoxLayout, QWidget


class JsonView(QWidget):
    def __init__(self, parent=None):
        super().__init__(parent)
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)
        self.text = QPlainTextEdit()
        self.text.setReadOnly(True)
        font = QFont("Cascadia Mono")
        font.setStyleHint(QFont.StyleHint.TypeWriter)
        font.setPointSize(9)
        self.text.setFont(font)
        lay.addWidget(self.text, 1)
        row = QHBoxLayout()
        row.addStretch(1)
        copy = QPushButton("Скопировать")
        copy.clicked.connect(self._copy)
        row.addWidget(copy)
        lay.addLayout(row)

    def show_data(self, data) -> None:
        self.text.setPlainText(json.dumps(data, ensure_ascii=False, indent=2))

    def _copy(self):
        QGuiApplication.clipboard().setText(self.text.toPlainText())
