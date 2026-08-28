"""python -m eestudio [--root PATH] [--selftest] [--screenshot DIR] [--size WxH]
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from eestudio.ui.app import run  # noqa: E402

if __name__ == "__main__":
    raise SystemExit(run(sys.argv))
