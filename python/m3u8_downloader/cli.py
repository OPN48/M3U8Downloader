"""Command-line interface compatible with the legacy pyM3u8Download.py flags."""

import argparse
import sys

from .download import DownloadError, download, parse_header_list
from .parser import PlaylistError


def _normalize_argv(argv):
    args = list(argv)
    rewritten = []
    for item in args:
        if item == "-help":
            rewritten.append("-h")
        else:
            rewritten.append(item)
    if rewritten:
        first = rewritten[0]
        if first and not first.startswith("-") and "://" in first:
            rewritten = ["-u", first] + rewritten[1:]
    return rewritten


def build_parser():
    parser = argparse.ArgumentParser(
        prog="pyM3u8Download.py",
        description="Download an HLS/M3U8 playlist and merge the segments.",
        formatter_class=argparse.ArgumentDefaultsHelpFormatter,
    )
    parser.add_argument(
        "url_pos",
        nargs="?",
        help="m3u8 download URL (legacy positional form)",
    )
    parser.add_argument("-u", "--url", dest="url", default="", help="m3u8 download URL")
    parser.add_argument(
        "-d",
        "--dlpath",
        dest="dlpath",
        default="downloads",
        help="download folder",
    )
    parser.add_argument(
        "-t",
        "--type",
        dest="type",
        default="mp4",
        help="output type; mp4 remuxes with ffmpeg when available",
    )
    parser.add_argument(
        "-n",
        "--name",
        dest="name",
        default="new",
        help="merged output file name without extension",
    )
    parser.add_argument(
        "-w",
        "--threads",
        dest="threads",
        type=int,
        default=5,
        help="concurrent download threads",
    )
    parser.add_argument(
        "-H",
        "--header",
        dest="headers",
        action="append",
        default=[],
        help="HTTP header 'Name: Value' (repeatable)",
    )
    parser.add_argument(
        "--timeout",
        dest="timeout",
        type=float,
        default=30.0,
        help="HTTP timeout in seconds",
    )
    parser.add_argument(
        "--retries",
        dest="retries",
        type=int,
        default=5,
        help="per-request retry count after the first attempt",
    )
    return parser


def main(argv=None):
    argv = sys.argv[1:] if argv is None else list(argv)
    if not argv:
        build_parser().print_help()
        return 0

    parser = build_parser()
    ns = parser.parse_args(_normalize_argv(argv))
    url = ns.url or ns.url_pos or ""
    if not url:
        parser.print_help()
        return 1

    try:
        headers = parse_header_list(ns.headers)
        download(
            url=url,
            dlpath=ns.dlpath,
            name=ns.name,
            output_type=ns.type,
            threads=ns.threads,
            headers=headers,
            timeout=ns.timeout,
            retries=ns.retries,
        )
    except ImportError as exc:
        print(str(exc), file=sys.stderr)
        return 1
    except (PlaylistError, DownloadError, ValueError) as exc:
        print("Error: %s" % exc, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
