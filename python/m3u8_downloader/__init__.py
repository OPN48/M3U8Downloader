"""HLS/M3U8 downloader package."""

__version__ = "1.0.0"

from .parser import PlaylistError, parse_playlist, select_best_variant
from .urlutil import resolve_url

__all__ = [
    "PlaylistError",
    "parse_playlist",
    "select_best_variant",
    "resolve_url",
    "__version__",
]
