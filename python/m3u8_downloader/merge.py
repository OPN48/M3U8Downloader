"""Merge downloaded HLS segments into a single media file."""

import os
import shutil
import subprocess
from pathlib import Path


class MergeError(RuntimeError):
    """Raised when segments cannot be merged."""


def concat_files(paths, dest):
    """Concatenate *paths* in order into *dest* using binary IO."""
    dest = Path(dest)
    dest.parent.mkdir(parents=True, exist_ok=True)
    if not paths:
        raise MergeError("no segment files to merge")
    tmp = dest.with_name(dest.name + ".part")
    with open(tmp, "wb") as out:
        for path in paths:
            src = Path(path)
            if not src.is_file():
                raise MergeError("missing segment file: %s" % src)
            with open(src, "rb") as inp:
                shutil.copyfileobj(inp, out, 1024 * 1024)
    os.replace(tmp, dest)
    return dest


def ffmpeg_available():
    return shutil.which("ffmpeg") is not None


def remux_to_mp4(src, dest, ffmpeg_bin=None):
    """Remux *src* to *dest* with ffmpeg stream copy. Returns dest path."""
    ffmpeg = ffmpeg_bin or shutil.which("ffmpeg")
    if not ffmpeg:
        raise MergeError("ffmpeg is not available")
    src = Path(src)
    dest = Path(dest)
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_name(dest.stem + ".remux.tmp.mp4")
    cmd = [
        ffmpeg,
        "-y",
        "-hide_banner",
        "-loglevel",
        "error",
        "-i",
        str(src),
        "-c",
        "copy",
        "-movflags",
        "+faststart",
        str(tmp),
    ]
    try:
        subprocess.run(cmd, check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    except subprocess.CalledProcessError as exc:
        if tmp.exists():
            tmp.unlink()
        err = exc.stderr.decode("utf-8", "replace") if exc.stderr else str(exc)
        raise MergeError("ffmpeg remux failed: %s" % err.strip()) from exc
    os.replace(tmp, dest)
    return dest


def merge_segments(
    segment_paths,
    output_dir,
    name="new",
    output_type="mp4",
    is_fmp4=False,
):
    """Merge segments and optionally remux to MP4.

    Returns the path of the final media file.
    """
    output_dir = Path(output_dir)
    output_dir.mkdir(parents=True, exist_ok=True)
    output_type = (output_type or "mp4").lower().lstrip(".")
    concat_ext = "mp4" if is_fmp4 else "ts"
    concat_path = output_dir / ("%s.concat.%s" % (name, concat_ext))
    concat_files(segment_paths, concat_path)

    if output_type != "mp4":
        final_path = output_dir / ("%s.%s" % (name, output_type or concat_ext))
        if concat_path != final_path:
            os.replace(concat_path, final_path)
        return final_path

    mp4_path = output_dir / ("%s.mp4" % name)
    if ffmpeg_available():
        try:
            remux_to_mp4(concat_path, mp4_path)
            if concat_path.exists():
                concat_path.unlink()
            return mp4_path
        except MergeError as exc:
            print("ffmpeg remux failed (%s); keeping concatenated file." % exc)
    else:
        print(
            "ffmpeg was not found; wrote concatenated .%s. "
            "Install ffmpeg to remux to MP4." % concat_ext
        )

    fallback = mp4_path if is_fmp4 else output_dir / ("%s.ts" % name)
    if concat_path != fallback:
        os.replace(concat_path, fallback)
    return fallback
