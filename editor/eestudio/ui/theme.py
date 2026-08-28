"""Профессиональная тёмная тема (палитра уровня JetBrains Darcula New UI).

Без эмодзи и «игрушечных» цветов: сдержанная панельная графика, тонкие рамки,
рамки фокуса акцентным цветом, аккуратные таблицы и заголовки с керном-подписью.
"""
from __future__ import annotations

# ----- палитра
BG = "#1e1f22"            # фон окна
SIDEBAR = "#191a1d"       # левый рельс
PANEL = "#24262b"         # карточки/поля ввода
PANEL2 = "#2b2d31"        # кнопки, бейджи
HOVER = "#30343a"
BORDER = "#393b40"        # тонкая рамка
TEXT = "#dfe1e5"
MUTED = "#8f96a1"         # приглушённый текст
ACCENT = "#3574f0"        # JetBrains-голубой
ACCENT_SOFT = "#2d4a80"   # фон выделения списков
SELECTION = "#2e436e"
ERROR = "#f75464"
WARN = "#d89a38"
OKC = "#62b071"
CODE_FONT = "Cascadia Mono, JetBrains Mono, Consolas"
UI_FONT = "Segoe UI, Noto Sans, Arial"

STYLE = f"""
* {{ font-family: {UI_FONT}; }}
QMainWindow, QDialog {{ background: {BG}; }}
QWidget {{ background: {BG}; color: {TEXT}; font-size: 13px; }}

/* ---------- левый рельс навигации ---------- */
QFrame#sidebar {{ background: {SIDEBAR}; border-right: 1px solid {BORDER}; }}
QLabel#appName {{ font-size: 15px; font-weight: 600; padding: 14px 16px 2px 16px; }}
QLabel#appVersion {{ color: {MUTED}; font-size: 11px; padding: 0 16px 12px 16px; }}
QListWidget#nav {{ background: {SIDEBAR}; border: none; outline: none; padding: 2px 6px; }}
QListWidget#nav::item {{
    height: 32px; border-radius: 5px; padding-left: 8px; margin: 1px 0;
    color: {MUTED};
}}
QListWidget#nav::item:hover {{ background: {HOVER}; color: {TEXT}; }}
QListWidget#nav::item:selected {{
    background: {ACCENT_SOFT}; color: {TEXT};
    border-left: 2px solid {ACCENT};
}}

/* ---------- панели и карточки ---------- */
QFrame#panel {{
    background: {PANEL}; border: 1px solid {BORDER}; border-radius: 6px;
}}
QFrame#card {{
    background: {PANEL2}; border: 1px solid {BORDER}; border-radius: 6px;
}}

/* ---------- типографика ---------- */
QLabel#title {{ font-size: 17px; font-weight: 600; }}
QLabel#h2 {{
    color: {MUTED}; font-size: 11px; font-weight: 600; letter-spacing: 0.06em;
    text-transform: uppercase;
}}
QLabel#muted {{ color: {MUTED}; }}
QLabel#badge {{
    background: {PANEL2}; border: 1px solid {BORDER}; border-radius: 4px;
    padding: 1px 8px; color: {MUTED}; font-size: 11px;
}}
QLabel#badgeTick {{ background: #1d3328; border: 1px solid #28503a; border-radius: 4px;
    padding: 1px 8px; color: #74c493; font-size: 11px; }}
QLabel#badgeInstant {{ background: #332230; border: 1px solid #5c3a55; border-radius: 4px;
    padding: 1px 8px; color: #d494c8; font-size: 11px; }}
QLabel#badgeState {{ background: #33301c; border: 1px solid #5c532a; border-radius: 4px;
    padding: 1px 8px; color: #e0c36c; font-size: 11px; }}

/* ---------- ввод ---------- */
QLineEdit, QPlainTextEdit, QTextEdit, QSpinBox, QDoubleSpinBox, QComboBox {{
    background: {PANEL}; border: 1px solid {BORDER}; border-radius: 4px;
    padding: 4px 7px; selection-background-color: {SELECTION};
    min-height: 20px;
}}
QLineEdit:hover, QPlainTextEdit:hover, QSpinBox:hover, QDoubleSpinBox:hover, QComboBox:hover {{
    border-color: #4a4d53;
}}
QLineEdit:focus, QPlainTextEdit:focus, QTextEdit:focus, QSpinBox:focus,
QDoubleSpinBox:focus, QComboBox:focus {{
    border-color: {ACCENT};
}}
QLineEdit:disabled, QComboBox:disabled {{ color: {MUTED}; }}
QLineEdit[valid="false"] {{ border-color: {ERROR}; }}
QComboBox::drop-down {{ border: none; width: 22px; }}
QComboBox QAbstractItemView {{
    background: {PANEL}; border: 1px solid {BORDER}; outline: none;
}}
QComboBox QAbstractItemView::item:selected {{ background: {ACCENT_SOFT}; }}
QSpinBox::up-button, QSpinBox::down-button, QDoubleSpinBox::up-button, QDoubleSpinBox::down-button {{
    background: transparent; border: none; width: 16px;
}}
QAbstractSpinBox {{ qproperty-buttonSymbols: UpDownArrows; }}

QCheckBox {{ spacing: 7px; }}
QCheckBox::indicator {{
    width: 14px; height: 14px; border-radius: 3px;
    border: 1px solid {BORDER}; background: {PANEL};
}}
QCheckBox::indicator:hover {{ border-color: #565a62; }}
QCheckBox::indicator:checked {{ background: {ACCENT}; border-color: {ACCENT}; }}
QCheckBox:disabled {{ color: {MUTED}; }}

/* ---------- кнопки ---------- */
QPushButton {{
    background: {PANEL2}; border: 1px solid {BORDER}; border-radius: 5px;
    padding: 5px 14px;
}}
QPushButton:hover {{ background: {HOVER}; border-color: #4a4d53; }}
QPushButton:pressed {{ background: {PANEL}; }}
QPushButton:focus {{ border-color: {ACCENT}; }}
QPushButton#primary {{
    background: {ACCENT}; border-color: {ACCENT}; color: #ffffff; font-weight: 600;
}}
QPushButton#primary:hover {{ background: #4482f5; border-color: #4482f5; }}
QPushButton#primary:pressed {{ background: #2c63d4; }}
QPushButton#danger {{ border-color: {ERROR}; color: {ERROR}; background: transparent; }}
QPushButton#danger:hover {{ background: #3a2a2c; }}
QPushButton:disabled {{ color: {MUTED}; border-color: {BORDER}; background: {PANEL}; }}
QPushButton#iconBtn {{ padding: 2px; border-radius: 4px; min-width: 26px; min-height: 26px; }}

/* ---------- списки и таблицы ---------- */
QListWidget, QTreeWidget, QTableWidget {{
    background: {PANEL}; border: 1px solid {BORDER}; border-radius: 5px;
    outline: none; gridline-color: {BORDER};
}}
QTreeWidget::item, QListWidget::item {{ padding: 4px 3px; border: none; }}
QListWidget::item:selected, QTreeWidget::item:selected {{
    background: {ACCENT_SOFT}; color: {TEXT};
}}
QListWidget::item:hover:!selected, QTreeWidget::item:hover:!selected {{ background: {HOVER}; }}
QTableWidget::item {{ padding: 3px 5px; }}
QTableWidget::item:selected {{ background: {ACCENT_SOFT}; }}
QHeaderView::section {{
    background: {PANEL}; color: {MUTED}; border: none; border-bottom: 1px solid {BORDER};
    padding: 5px 6px; font-weight: 600; font-size: 12px;
}}
QTableCornerButton::section {{ background: {PANEL}; border: none; }}

/* ---------- табы ---------- */
QTabWidget::pane {{ border: 1px solid {BORDER}; border-radius: 5px; top: -1px; }}
QTabBar::tab {{
    background: transparent; color: {MUTED}; padding: 6px 14px;
    border: 1px solid transparent; border-bottom: none;
    border-top-left-radius: 5px; border-top-right-radius: 5px;
}}
QTabBar::tab:hover {{ color: {TEXT}; }}
QTabBar::tab:selected {{
    background: {PANEL}; color: {TEXT}; border-color: {BORDER};
}}

/* ---------- скролл ---------- */
QScrollBar:vertical {{ width: 10px; background: transparent; margin: 2px; }}
QScrollBar::handle:vertical {{ background: #3f434b; border-radius: 4px; min-height: 30px; }}
QScrollBar::handle:vertical:hover {{ background: #525865; }}
QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical {{ height: 0; }}
QScrollBar:horizontal {{ height: 10px; background: transparent; margin: 2px; }}
QScrollBar::handle:horizontal {{ background: #3f434b; border-radius: 4px; min-width: 30px; }}
QScrollBar::handle:horizontal:hover {{ background: #525865; }}
QScrollBar::add-line:horizontal, QScrollBar::sub-line:horizontal {{ width: 0; }}

/* ---------- разное ---------- */
QToolTip {{ background: {PANEL2}; color: {TEXT}; border: 1px solid {BORDER}; padding: 4px 6px; }}
QMenu {{ background: {PANEL}; border: 1px solid {BORDER}; padding: 4px; }}
QMenu::item {{ padding: 5px 18px; border-radius: 4px; }}
QMenu::item:selected {{ background: {ACCENT_SOFT}; }}
QMenu::separator {{ height: 1px; background: {BORDER}; margin: 4px 8px; }}
QMenuBar {{ background: {BG}; }}
QMenuBar::item:selected {{ background: {HOVER}; border-radius: 4px; }}
QStatusBar {{ background: {SIDEBAR}; border-top: 1px solid {BORDER}; color: {MUTED}; }}
QStatusBar QLabel {{ background: transparent; }}
QSplitter::handle {{ background: {BORDER}; }}
QSplitter::handle:vertical {{ height: 1px; }}
QSplitter::handle:horizontal {{ width: 1px; }}
QScrollArea {{ border: none; background: transparent; }}
QGroupBox {{
    border: 1px solid {BORDER}; border-radius: 6px; margin-top: 18px; padding-top: 10px;
}}
QGroupBox::title {{
    subcontrol-origin: margin; left: 10px; color: {MUTED}; font-weight: 600; font-size: 12px;
}}
"""


def apply(app) -> None:
    from PySide6.QtGui import QColor, QFont, QPalette
    app.setStyle("Fusion")
    font = QFont("Segoe UI")
    if not font.exactMatch():
        font = QFont("Arial")
    font.setPointSize(9)
    app.setFont(font)
    pal = QPalette()
    pal.setColor(QPalette.ColorRole.Window, QColor(BG))
    pal.setColor(QPalette.ColorRole.WindowText, QColor(TEXT))
    pal.setColor(QPalette.ColorRole.Base, QColor(PANEL))
    pal.setColor(QPalette.ColorRole.AlternateBase, QColor(PANEL2))
    pal.setColor(QPalette.ColorRole.Text, QColor(TEXT))
    pal.setColor(QPalette.ColorRole.Button, QColor(PANEL2))
    pal.setColor(QPalette.ColorRole.ButtonText, QColor(TEXT))
    pal.setColor(QPalette.ColorRole.Highlight, QColor(SELECTION))
    pal.setColor(QPalette.ColorRole.HighlightedText, QColor(TEXT))
    pal.setColor(QPalette.ColorRole.PlaceholderText, QColor(MUTED))
    pal.setColor(QPalette.ColorRole.ToolTipBase, QColor(PANEL2))
    pal.setColor(QPalette.ColorRole.ToolTipText, QColor(TEXT))
    app.setPalette(pal)
    app.setStyleSheet(STYLE)
