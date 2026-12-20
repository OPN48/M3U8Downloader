import sys
import tempfile
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from unittest.mock import patch
from urllib.parse import urlparse

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from m3u8_downloader.download import download


class _RouteHandler(BaseHTTPRequestHandler):
    routes = {}

    def log_message(self, format, *args):
        return

    def do_GET(self):
        parsed = urlparse(self.path)
        route = self.routes.get(parsed.path)
        if route is None:
            self.send_error(404)
            return
        status, body, extra = route
        payload = body
        response_status = status
        range_header = self.headers.get("Range")
        if range_header and range_header.startswith("bytes="):
            spec = range_header.split("=", 1)[1]
            start_s, end_s = spec.split("-", 1)
            start = int(start_s)
            end = int(end_s) if end_s else len(body) - 1
            payload = body[start : end + 1]
            response_status = 206
        self.send_response(response_status)
        self.send_header("Content-Length", str(len(payload)))
        for key, value in extra.items():
            self.send_header(key, value)
        self.end_headers()
        self.wfile.write(payload)


class LocalServer:
    def __init__(self, routes):
        handler = type("Handler", (_RouteHandler,), {"routes": routes})
        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        self.thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)

    @property
    def origin(self):
        host, port = self.httpd.server_address
        return "http://%s:%s" % (host, port)

    def start(self):
        self.thread.start()
        return self

    def stop(self):
        self.httpd.shutdown()
        self.httpd.server_close()
        self.thread.join(timeout=2)


def _ok(body, content_type="application/octet-stream"):
    return (200, body, {"Content-Type": content_type})


class DownloadTests(unittest.TestCase):
    def test_download_map_byterange_and_merge(self):
        init = b"MITNC-1.0"
        fragments = b"NOCLAUDE"
        playlist = (
            "#EXTM3U\n"
            '#EXT-X-MAP:URI="media.mp4",BYTERANGE="9@0"\n'
            "#EXTINF:1,\n"
            "#EXT-X-BYTERANGE:4@9\n"
            "media.mp4\n"
            "#EXTINF:1,\n"
            "#EXT-X-BYTERANGE:4\n"
            "media.mp4\n"
            "#EXT-X-ENDLIST\n"
        ).encode("utf-8")
        # MAP BYTERANGE 9@0 reads MITNC-1.0 from the start of media.mp4:
        # bytes 0-8 = MITNC-1.0, 9-12 = NOCL, 13-16 = AUDE.
        combined = init + fragments
        routes = {
            "/index.m3u8": _ok(playlist, "application/vnd.apple.mpegurl"),
            "/media.mp4": _ok(combined),
        }
        server = LocalServer(routes).start()
        try:
            with tempfile.TemporaryDirectory() as tmp:
                with patch("m3u8_downloader.merge.ffmpeg_available", return_value=False):
                    result = download(
                        server.origin + "/index.m3u8",
                        dlpath=tmp,
                        name="movie",
                        output_type="mp4",
                        threads=1,
                        retries=1,
                    )
                self.assertEqual(Path(result).read_bytes(), combined)
                parts = Path(tmp) / "segments"
                self.assertEqual((parts / "map00000_media.mp4").read_bytes(), init)
                self.assertEqual((parts / "00000_media.mp4").read_bytes(), b"NOCL")
                self.assertEqual((parts / "00001_media.mp4").read_bytes(), b"AUDE")
        finally:
            server.stop()


if __name__ == "__main__":
    unittest.main()
