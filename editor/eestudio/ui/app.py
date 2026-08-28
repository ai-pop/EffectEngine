"""Точка входа приложения.

Флаги:
    --root PATH         открыть этот корень конфига
    --selftest          прогнать юнит-тесты ядра без GUI (exit 0 = зелёные)
    --screenshot DIR    открыть окно, снять скриншот каждой страницы в DIR, выйти
    --size WxH          размер окна (напр. 1480x940)
"""
from __future__ import annotations

import sys
import unittest
from pathlib import Path


def _selftest() -> int:
    root = Path(__file__).resolve().parent.parent
    sys.path.insert(0, str(root.parent))  # позволяет импортировать пакет eestudio
    loader = unittest.TestLoader()
    suite = loader.discover(str(root / "tests"), pattern="test*.py")
    result = unittest.TextTestRunner(verbosity=1).run(suite)
    return 0 if result.wasSuccessful() else 1


def run(argv: list | None = None) -> int:
    argv = list(sys.argv if argv is None else argv)
    args = argv[1:]  # argv[0] — имя модуля

    root_path = ""
    shot_dir = ""
    width, height = 1360, 830
    i = 0
    while i < len(args):
        a = args[i]
        if a == "--root" and i + 1 < len(args):
            root_path = args[i + 1]
            i += 2
        elif a == "--selftest":
            return _selftest()
        elif a == "--screenshot" and i + 1 < len(args):
            shot_dir = args[i + 1]
            i += 2
        elif a == "--size" and i + 1 < len(args):
            try:
                w, h = args[i + 1].lower().split("x")
                width, height = int(w), int(h)
            except ValueError:
                pass
            i += 2
        else:
            i += 1

    # импорт Qt — только после самотеста, чтобы --selftest работал и без GUI окружения
    from PySide6.QtWidgets import QApplication
    from . import theme
    from .main_window import MainWindow

    app = QApplication(sys.argv[:1])
    app.setApplicationName("EffectEngine Studio")
    app.setOrganizationName("GardenXas")
    theme.apply(app)

    win = MainWindow(root_path=root_path)
    win.resize(width, height)
    win.show()

    if shot_dir:
        from PySide6.QtCore import QTimer
        out = Path(shot_dir)
        out.mkdir(parents=True, exist_ok=True)
        shots = []

        def take(step=0):
            if step >= win.stack.count():
                _extras()
                return
            win.nav.setCurrentRow(step)
            app.processEvents()
            name = f"page_{step:02d}_{win.stack.widget(step).__class__.__name__.lower()}.png"
            path = out / name
            ok = win.grab().save(str(path), "PNG")
            print(("SHOT OK  " if ok else "SHOT FAIL ") + str(path), flush=True)
            shots.append(path)
            QTimer.singleShot(450, lambda: take(step + 1))

        def _extras():
            # глубокие QA-кадры: редактор с эффектом, симуляция после запуска,
            # триггеры с выбранным правилом
            try:
                entry = None
                if win.effects_list.list.count():
                    for i in range(win.effects_list.list.count()):
                        item = win.effects_list.list.item(i)
                        data = item.data(0x0100)  # UserRole
                        win.effects_list.list.setCurrentItem(item)
                        entry = data
                    win.nav.setCurrentRow(2)
                    app.processEvents()
                if win.effects_editor.doc is not None:
                    path = out / "page_07_effect_editor.png"
                    ok = win.grab().save(str(path), "PNG")
                    print(("SHOT OK  " if ok else "SHOT FAIL ") + str(path), flush=True)
                    shots.append(path)
                # симулятор: выбрать тот же эффект и прогнать
                win.nav.setCurrentRow(4)
                for i in range(1, win.simulate.combo.count()):
                    win.simulate.combo.setCurrentIndex(i)
                    win.simulate.run_sim()
                    row_count = win.simulate.table.rowCount()
                    if row_count:
                        print(f"SIM ROWS: {row_count}", flush=True)
                        path = out / "page_08_simulate_filled.png"
                        ok = win.grab().save(str(path), "PNG")
                        print(("SHOT OK  " if ok else "SHOT FAIL ") + str(path), flush=True)
                        shots.append(path)
                        break
                # триггеры: выбрать строку (форма соберётся)
                win.nav.setCurrentRow(3)
                if win.triggers.table.rowCount():
                    win.triggers.table.selectRow(0)
                    app.processEvents()
                    path = out / "page_09_trigger_inspector.png"
                    ok = win.grab().save(str(path), "PNG")
                    print(("SHOT OK  " if ok else "SHOT FAIL ") + str(path), flush=True)
                    shots.append(path)
            except Exception as e:  # noqa: BLE001
                import traceback
                traceback.print_exc()
            names = ", ".join(p.name for p in shots)
            print(f"SCREENSHOTS: {len(shots)} -> {out} [{names}]", flush=True)
            app.quit()

        QTimer.singleShot(1200, take)

    return app.exec()
