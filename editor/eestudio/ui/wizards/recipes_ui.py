"""Страница визардов: рецепт → параметры → живой предпросмотр JSON → «Создать».

Созданный эффект улетает в редактор эффекта (сигнал created); опциональный триггер
дописывается в triggers.json (файл сохраняется сразу — в редакторе триггеров перечитается).
"""
from __future__ import annotations

from PySide6.QtCore import Qt, Signal
from PySide6.QtWidgets import (
    QCheckBox, QFrame, QHBoxLayout, QLabel, QListWidget, QListWidgetItem, QMessageBox,
    QPushButton, QSplitter, QVBoxLayout, QWidget,
)

from ...core import io, recipes, schema
from ..state import STATE
from ..widgets.forms import SchemaForm
from ..widgets.json_view import JsonView
from ..icons import icon


def _F(key, kind, default, **kw):
    return schema.Field(key, kind, default, **kw)


_RECIPE_PARAMS = {
    "dot": (
        _F("effect_id", "text", "acid_bite", title="ID эффекта", help="[a-z0-9_]+"),
        _F("name_ru", "text", "", title="Имя (справочно, в json не пишется)"),
        _F("damage", "float", 1.0, title="Урон за тик", min_value=0.0),
        _F("interval_s", "float", 2.0, title="Интервал урона (с)", min_value=0.05),
        _F("duration_s", "float", 8.0, title="Длительность (с)", min_value=0.2),
        _F("color", "color", "#7CB342", title="Цвет частиц/виниетки"),
        _F("damage_type", "text", "effectengine:generic", title="Тип урона"),
        _F("with_trigger", "bool", True, title="Создать и триггер оружия"),
        _F("weapon_class", "text", "sword", title="Класс оружия (пусто = любое)"),
        _F("chance", "float", 0.25, title="Шанс 0..1", min_value=0.0, max_value=1.0),
    ),
    "dash": (
        _F("effect_id", "text", "dash", title="ID эффекта"),
        _F("forward", "float", 1.2, title="Толчок вперёд", min_value=0.0),
        _F("up", "float", 0.55, title="Толчок вверх", min_value=0.0),
        _F("color", "color", "#4FC3F7", title="Цвет следа"),
        _F("trail", "bool", True, title="След частиц"),
        _F("cooldown_item", "text", "minecraft:ender_pearl", title="Предмет кулдауна (пусто = выкл)"),
        _F("cooldown_s", "float", 30.0, title="Кулдаун (с)", min_value=0.0),
        _F("title", "text", "&bРывок!", title="Текст на экран"),
    ),
    "shield": (
        _F("effect_id", "text", "aegis", title="ID эффекта"),
        _F("capacity", "float", 10.0, title="Ёмкость щита (HP)", min_value=0.5),
        _F("recharge_delay_s", "float", 5.0, title="Пауза до перезарядки (с)", min_value=0.0),
        _F("recharge_per_tick", "float", 0.25, title="Восстановление за тик", min_value=0.0),
        _F("color", "color", "#90CAF9", title="Цвет"),
        _F("title", "text", "&9Щит активен", title="Текст на экран"),
    ),
    "aura_food": (
        _F("effect_id", "text", "food_aura", title="ID эффекта"),
        _F("interval_s", "float", 20.0, title="Интервал подкормки (с)", min_value=0.5),
        _F("color", "color", "#FFB74D", title="Цвет"),
    ),
    "blank": (
        _F("effect_id", "text", "new_effect", title="ID эффекта"),
    ),
}


class WizardsPage(QWidget):
    created = Signal(dict, object)     # effect dict, trigger dict | None

    def __init__(self, parent=None):
        super().__init__(parent)
        lay = QVBoxLayout(self)
        lay.setContentsMargins(0, 0, 0, 0)

        head = QLabel("Визарды эффектов")
        head.setObjectName("title")
        lay.addWidget(head)
        sub = QLabel("Ответьте на 2–6 вопросов — получите готовый эффект (и триггер, где он нужен). "
                     "Дальше он откроется в обычном редакторе.")
        sub.setObjectName("muted")
        lay.addWidget(sub)

        split = QSplitter()
        lay.addWidget(split, 1)

        self.recipes_list = QListWidget()
        for key in recipes.RECIPES:
            QListWidgetItem(recipes.RECIPE_TITLES[key], self.recipes_list)
        self.recipes_list.currentRowChanged.connect(self._build_params)
        split.addWidget(self.recipes_list)

        right = QWidget()
        rl = QVBoxLayout(right)
        rl.setContentsMargins(0, 0, 0, 0)
        self.params_box = QFrame()
        self.params_box.setObjectName("panel")
        self.params_lay = QVBoxLayout(self.params_box)
        rl.addWidget(self.params_box)
        self.add_trigger = QCheckBox("Добавить возвращаемый триггер прямо в triggers.json")
        self.add_trigger.setChecked(True)
        rl.addWidget(self.add_trigger)
        self.preview = JsonView()
        rl.addWidget(self.preview, 1)
        create = QPushButton(icon("wand", "active"), "Создать эффект")
        create.setObjectName("primary")
        create.clicked.connect(self._create)
        rl.addWidget(create)
        split.addWidget(right)
        split.setSizes([320, 900])

        self._params = {}
        self.recipes_list.setCurrentRow(0)

    # ------------------------------------------------------------------ параметры

    def _recipe_key(self) -> str:
        row = self.recipes_list.currentRow()
        if row < 0:
            return "blank"
        return recipes.RECIPES[row]

    def _build_params(self):
        while self.params_lay.count():
            item = self.params_lay.takeAt(0)
            if item.widget():
                item.widget().deleteLater()
        self._params = {}
        key = self._recipe_key()
        fields = _RECIPE_PARAMS.get(key, ())
        for f in fields:
            self._params[f.key] = f.default
        form = SchemaForm(fields, self._params, self, omit_defaults=False)
        form.edited.connect(self._refresh_preview)
        self.params_lay.addWidget(QLabel(recipes.RECIPE_TITLES.get(key, key)))
        self.params_lay.addWidget(form)
        self.params_lay.addStretch(1)
        self._refresh_preview()

    def _current_doc(self):
        key = self._recipe_key()
        kwargs = {k: v for k, v in self._params.items()}
        if key == "dot" and not kwargs.get("name_ru"):
            kwargs["name_ru"] = str(kwargs.get("effect_id", ""))
        try:
            return key, recipes.make(key, **kwargs)
        except TypeError:
            # визард показывает все параметры, даже если рецепт часть игнорирует
            return key, (io.new_effect_scaffold(str(kwargs.get("effect_id", "new_effect"))), None)

    def _refresh_preview(self):
        key, (eff, trig) = self._current_doc()
        doc = {"effect (черновик)": eff}
        if trig:
            doc["trigger (пойдёт в triggers.json)"] = trig
        self.preview.show_data(doc)

    # ------------------------------------------------------------------ создание

    def _create(self):
        key, (eff, trig) = self._current_doc()
        if not str(eff.get("id", "")).strip():
            QMessageBox.warning(self, "Нет id", "Заполните ID эффекта.")
            return
        want_trigger = trig if (trig and self.add_trigger.isChecked()) else None
        if want_trigger is not None:
            root = STATE.root
            if root is None:
                QMessageBox.warning(self, "Нет корня",
                                    "Откройте корень конфига на главной — "
                                    "триггер не будет создан на этот раз.")
                want_trigger = None
            else:
                doc = root.triggers if isinstance(root.triggers, dict) else {"triggers": []}
                doc.setdefault("triggers", [])
                names = {str(t.get("name")) for t in doc["triggers"] if isinstance(t, dict)}
                base = str(want_trigger.get("name", "rule"))
                name, n = base, 1
                while name in names:
                    n += 1
                    name = f"{base}_{n}"
                want_trigger = dict(want_trigger)
                want_trigger["name"] = name
                doc["triggers"].append(want_trigger)
                path = root.triggers_file or (root.path / "triggers.json")
                try:
                    io.save_json(path, doc)
                    STATE.rescan()
                except OSError as e:
                    QMessageBox.critical(self, "Не удалось сохранить triggers.json", str(e))
                    want_trigger = None
        self.created.emit(eff, want_trigger)
