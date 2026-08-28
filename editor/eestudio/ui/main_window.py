"""Главное окно: левый рельс навигации со векторными иконками, страницы, статус-бар.
"""
from __future__ import annotations

from PySide6.QtCore import QSize, Qt
from PySide6.QtGui import QAction, QKeySequence
from PySide6.QtWidgets import (
    QFrame, QHBoxLayout, QLabel, QListWidget, QListWidgetItem, QMainWindow,
    QMessageBox, QStackedWidget, QVBoxLayout, QWidget,
)

from .effects.editor import EffectEditorPage, EffectListPanel
from .home import HomePage
from .icons import icon
from .packs.manager import PacksPage
from .simulate.runner import SimulatePage
from .state import STATE
from .triggers.editor import TriggersPage
from .validate_page import ValidatePage
from .wizards.recipes_ui import WizardsPage

_PAGES = (
    ("home", "Главная", "home"),
    ("wizards", "Визарды", "wand"),
    ("effects", "Эффекты", "flask"),
    ("triggers", "Триггеры", "bolt"),
    ("simulate", "Симулятор", "activity"),
    ("packs", "Пакеты", "box"),
    ("validate", "Валидация", "shield"),
)


class MainWindow(QMainWindow):
    def __init__(self, root_path: str = "", parent=None):
        super().__init__(parent)
        self.setWindowTitle("EffectEngine Studio")
        self.resize(1360, 830)
        self.setMinimumSize(1120, 700)

        central = QWidget()
        self.setCentralWidget(central)
        lay = QHBoxLayout(central)
        lay.setContentsMargins(0, 0, 0, 0)
        lay.setSpacing(0)

        # ---- рельс
        rail = QFrame()
        rail.setObjectName("sidebar")
        rail.setFixedWidth(208)
        rl = QVBoxLayout(rail)
        rl.setContentsMargins(0, 0, 0, 8)
        rl.setSpacing(0)
        name = QLabel("EffectEngine Studio")
        name.setObjectName("appName")
        ver = QLabel("визуальный конструктор пакетов · v1.0")
        ver.setObjectName("appVersion")
        rl.addWidget(name)
        rl.addWidget(ver)
        self.nav = QListWidget()
        self.nav.setObjectName("nav")
        self.nav.setIconSize(QSize(16, 16))
        for _key, title, ic in _PAGES:
            item = QListWidgetItem(title, self.nav)
            item.setIcon(icon(ic))
            item.setData(Qt.ItemDataRole.UserRole, _key)
        rl.addWidget(self.nav, 1)
        lay.addWidget(rail)

        content = QWidget()
        cl = QHBoxLayout(content)
        cl.setContentsMargins(0, 0, 0, 0)
        self.stack = QStackedWidget()
        cl.addWidget(self.stack)
        lay.addWidget(content, 1)

        self.home = HomePage()
        self.wizards = WizardsPage()
        self.effects_list = EffectListPanel()
        self.effects_editor = EffectEditorPage()
        effects_wrap = QWidget()
        el = QHBoxLayout(effects_wrap)
        el.setContentsMargins(0, 0, 0, 0)
        from PySide6.QtWidgets import QSplitter
        eff_split = QSplitter()
        eff_split.addWidget(self.effects_list)
        eff_split.addWidget(self.effects_editor)
        eff_split.setSizes([300, 1100])
        el.addWidget(eff_split)
        self.triggers = TriggersPage()
        self.simulate = SimulatePage()
        self.packs = PacksPage()
        self.validate = ValidatePage()

        self._pages = {}
        for (key, _t, _i), page in zip(_PAGES, (
                self.home, self.wizards, effects_wrap, self.triggers,
                self.simulate, self.packs, self.validate)):
            self._pages[key] = page
            self.stack.addWidget(page)

        self.nav.currentRowChanged.connect(self._switch)
        self.nav.setCurrentRow(0)

        self.home.wizardRequested.connect(lambda: self._switch_key("wizards"))
        self.effects_list.openRequested.connect(self.effects_editor.open_entry)
        self.effects_list.newRequested.connect(lambda: self._switch_key("wizards"))
        self.wizards.created.connect(self._effect_created)
        STATE.rootChanged.connect(self._on_root_changed)

        m_file = self.menuBar().addMenu("Файл")
        act_reload = QAction("Перечитать корень", self)
        act_reload.setShortcut(QKeySequence("F5"))
        act_reload.triggered.connect(lambda: STATE.rescan())
        m_file.addAction(act_reload)
        act_root = QAction("Сменить корень…", self)
        act_root.triggered.connect(lambda: self._switch_key("home"))
        m_file.addAction(act_root)
        m_file.addSeparator()
        act_save = QAction("Сохранить", self)
        act_save.setShortcut(QKeySequence("Ctrl+S"))
        act_save.triggered.connect(self._save_current)
        m_file.addAction(act_save)
        m_file.addSeparator()
        act_exit = QAction("Выход", self)
        act_exit.triggered.connect(self.close)
        m_file.addAction(act_exit)

        self.sb_root = QLabel("корень не открыт")
        self.sb_counts = QLabel("")
        self.sb_issues = QLabel("")
        self.statusBar().addWidget(self.sb_root, 1)
        self.statusBar().addPermanentWidget(self.sb_counts)
        self.statusBar().addPermanentWidget(self.sb_issues)
        self._on_root_changed()

        if root_path:
            STATE.set_root(root_path)
        elif STATE.candidates():
            STATE.set_root(STATE.candidates()[0])

    # ------------------------------------------------------------------ навигация

    def _switch(self, row: int):
        if 0 <= row < self.stack.count():
            self.stack.setCurrentIndex(row)
            for i in range(self.nav.count()):
                key = self.nav.item(i).data(Qt.ItemDataRole.UserRole)
                _icon = _PAGES[i][2]
                self.nav.item(i).setIcon(icon(_icon, "active" if i == row else "default"))
        self._sync_title()

    def _switch_key(self, key: str):
        row = next((i for i, (k, _t, _i) in enumerate(_PAGES) if k == key), 0)
        self.nav.setCurrentRow(row)

    def _effect_created(self, effect: dict, trigger):
        self.effects_editor.new_effect(effect)
        self._switch_key("effects")
        msg = "Эффект создан и открыт в редакторе. Проверьте поля и сохраните (Ctrl+S)."
        if trigger:
            msg += f"\n\nТриггер «{trigger.get('name')}» дописан в triggers.json."
        QMessageBox.information(self, "Визард", msg)

    # ------------------------------------------------------------------ сохранение

    def _save_current(self):
        row = self.nav.currentRow()
        key = _PAGES[row][0] if 0 <= row < len(_PAGES) else ""
        if key == "effects":
            self.effects_editor.save()
        elif key == "triggers":
            self.triggers.save()

    def _sync_title(self):
        marks = []
        if self.effects_editor.dirty:
            marks.append("эффект")
        if self.triggers.dirty:
            marks.append("триггеры")
        self.setWindowTitle("EffectEngine Studio" + ("  —  изменено: " + ", ".join(marks) if marks else ""))

    # ------------------------------------------------------------------ состояние

    def _on_root_changed(self):
        root = STATE.root
        self.effects_list.refresh()
        if root is None:
            self.sb_root.setText("корень не открыт (выбор на «Главной»)")
            self.sb_counts.setText("")
            self.sb_issues.setText("")
            return
        self.sb_root.setText(str(root.path))
        ok_effects = sum(1 for e in root.effects if e.ok)
        trig = len((root.triggers or {}).get("triggers", [])) if root.triggers else 0
        self.sb_counts.setText(f"эффектов {ok_effects} · триггеров {trig} · пакетов {len(root.packs)}")
        errors = sum(1 for i in STATE.issues if i.severity == "error")
        warns = sum(1 for i in STATE.issues if i.severity == "warn")
        self.sb_issues.setText("валидация чиста" if not errors and not warns
                               else f"валидация: {errors} ошибок, {warns} предупреждений")
        self._sync_title()
