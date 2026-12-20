#!/usr/bin/env python3
"""Compatibility entry point: python3 pyM3u8Download.py -u URL"""

import sys
from pathlib import Path

_ROOT = Path(__file__).resolve().parent
if str(_ROOT) not in sys.path:
    sys.path.insert(0, str(_ROOT))

from m3u8_downloader.cli import main

if __name__ == "__main__":
    sys.exit(main())
