"""Валидация всего корня: таблица Issue'ов (severity/файл/сообщение) + перепроверить.

Клик по строке — показ расширенной подсказки-объяснения, что именно движок сделает.
"""
from __future__ import annotations

from PySide6.QtCore import Qt
from PySide6.QtGui import QColor
from PySide6.QtWidgets import (
    QCheckBox, QFrame, QHBoxLayout, QLabel, QPushButton, QSplitter, QTableWidget,
    QTableWidgetItem, QTextEdit, QVBoxLayout, QWidget,
)

from . import theme
from .icons import icon
from .state import STATE

SEV_COLORS = {"error": theme.ERROR, "warn": theme.WARN, "info": theme.MUTED}
SEV_TITLE = {"error": "Ошибка", "warn": "Предупреждение", "info": "Инфо"}


class ValidatePage(QWidget):
    def __init__(self, parent=None):
        super().__init__(parent)
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)

        top = QHBoxLayout()
        head = QLabel("Валидация корня")
        head.setObjectName("title")
        top.addWidget(head, 1)
        self.summary = QLabel("—")
        self.summary.setObjectName("muted")
        top.addWidget(self.summary)
        rerun = QPushButton(icon("refresh"), "Перепроверить")
        rerun.setObjectName("primary")
        rerun.clicked.connect(lambda: STATE.rescan())
        top.addWidget(rerun)
        lay.addLayout(top)

        self.filters = {}
        fl = QHBoxLayout()
        for sev, title in (("error", f"ошибки"), ("warn", "предупреждения"), ("info", "инфо")):
            cb = QCheckBox(title)
            cb.setChecked(True)
            cb.toggled.connect(self._refilter)
            self.filters[sev] = cb
            fl.addWidget(cb)
        fl.addStretch(1)
        lay.addLayout(fl)

        split = QSplitter(Qt.Orientation.Vertical)
        lay.addWidget(split, 1)

        self.table = QTableWidget(0, 3)
        self.table.setHorizontalHeaderLabels(["уровень", "где", "сообщение"])
        self.table.setColumnWidth(0, 110)
        self.table.setColumnWidth(1, 380)
        self.table.itemSelectionChanged.connect(self._show_detail)
        split.addWidget(self.table)

        detail = QFrame()
        detail.setObjectName("panel")
        dl = QVBoxLayout(detail)
        dl.addWidget(QLabel("Что это значит для игры:"))
        self.detail = QTextEdit()
        self.detail.setReadOnly(True)
        dl.addWidget(self.detail)
        split.addWidget(detail)
        split.setSizes([520, 220])

        STATE.rootChanged.connect(self.reload)
        self.reload()

    # ------------------------------------------------------------------ данные

    def reload(self):
        root = STATE.root
        issues = list(STATE.issues)
        self._issues = issues
        self.table.setRowCount(len(issues))
        for r, issue in enumerate(issues):
            items = [
                QTableWidgetItem(SEV_TITLE.get(issue.severity, issue.severity)),
                QTableWidgetItem(issue.where),
                QTableWidgetItem(issue.message),
            ]
            color = QColor(SEV_COLORS.get(issue.severity, theme.TEXT))
            for it in items:
                it.setForeground(color)
            items[0].setData(Qt.ItemDataRole.UserRole, r)
            for c, it in enumerate(items):
                self.table.setItem(r, c, it)
        self.table.resizeColumnToContents(2)
        self._refilter()
        errors = sum(1 for i in issues if i.severity == "error")
        warns = sum(1 for i in issues if i.severity == "warn")
        infos = len(issues) - errors - warns
        if root is None:
            self.summary.setText("корень не открыт")
        elif not issues:
            self.summary.setText("проблем не найдено")
            self.detail.setPlainText("Валидация прошла чисто: движок загрузит все эффекты.\n\n"
                                     "Проверялось: id и unique, обязательные поля примитивов, "
                                     "стадии, applies в триггерах, шансы, иконки в assets пакетов.")
        else:
            self.summary.setText(f"ошибок {errors} · предупреждений {warns} · инфо {infos}")
            self.detail.setPlainText("Выберите строку сверху, чтобы увидеть объяснение.")

    def _refilter(self):
        want = {sev for sev, cb in self.filters.items() if cb.isChecked()}
        for r, issue in enumerate(self._issues):
            self.table.setRowHidden(r, issue.severity not in want)

    # ------------------------------------------------------------------ объяснение

    def _show_detail(self):
        rows = self.table.selectionModel().selectedRows()
        if not rows:
            return
        idx = self.table.item(rows[0].row(), 0).data(Qt.ItemDataRole.UserRole)
        if idx is None or idx >= len(self._issues):
            return
        issue = self._issues[idx]
        hints = {
            "error": "Движок такой файл ПРОПУСТИТ (или поле упадёт в дефолт с registry-hash-сообщением на сервере). "
                     "Исправьте и нажмите «Перепроверить».",
            "warn": "Движок ПОГЛОТИТ проблему (значение-дефолт или тихий пропуск). "
                    "На боевом сервере это читают в логе как WARN — лучше прибрать.",
            "info": "Не ошибка, а наблюдение (например, иконки пока нет в assets — в игре будет пустой квадрат).",
        }
        self.detail.setPlainText(
            f"{SEV_TITLE.get(issue.severity, issue.severity)} в «{issue.where}»\n\n"
            f"{issue.message}\n\n{hints.get(issue.severity, '')}\n\n"
            "Проверки идут из тех же правил, что реализованы в BehaviorRunner/Loader — "
            "то, что красное здесь, не пройдёт и на сервере.")
