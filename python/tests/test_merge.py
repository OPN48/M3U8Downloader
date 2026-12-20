import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from m3u8_downloader.merge import concat_files, merge_segments


class MergeTests(unittest.TestCase):
    def test_concat_files_preserves_order(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            parts = []
            payloads = [b"AAA", b"BBBB", b"CC"]
            for i, payload in enumerate(payloads):
                path = tmp_path / ("part-%d.bin" % i)
                path.write_bytes(payload)
                parts.append(path)
            dest = tmp_path / "out.bin"
            concat_files(parts, dest)
            self.assertEqual(dest.read_bytes(), b"AAABBBBCC")

    def test_merge_segments_concatenates_in_playlist_order(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            first = tmp_path / "00000_seg.ts"
            second = tmp_path / "00001_seg.ts"
            first.write_bytes(b"one-")
            second.write_bytes(b"two")
            # Pass reverse names but playlist order is first then second.
            result = merge_segments(
                [first, second],
                tmp_path,
                name="clip",
                output_type="ts",
                is_fmp4=False,
            )
            self.assertEqual(Path(result).read_bytes(), b"one-two")

    def test_fmp4_merge_places_init_before_fragments(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            init = tmp_path / "map00000_init.mp4"
            frag0 = tmp_path / "00000_seg.m4s"
            frag1 = tmp_path / "00001_seg.m4s"
            init.write_bytes(b"INIT")
            frag0.write_bytes(b"F0")
            frag1.write_bytes(b"F1")
            dest = tmp_path / "movie.concat.mp4"
            concat_files([init, frag0, frag1], dest)
            self.assertEqual(dest.read_bytes(), b"INITF0F1")

            with patch("m3u8_downloader.merge.ffmpeg_available", return_value=False):
                result = merge_segments(
                    [init, frag0, frag1],
                    tmp_path,
                    name="movie",
                    output_type="mp4",
                    is_fmp4=True,
                )
            self.assertEqual(Path(result).read_bytes(), b"INITF0F1")


if __name__ == "__main__":
    unittest.main()
