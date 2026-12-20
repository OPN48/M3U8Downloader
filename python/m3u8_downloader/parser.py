"""M3U8 playlist parser for HLS (RFC 8216)."""

from dataclasses import dataclass, field
from typing import List, Optional, Union

from .crypto import parse_iv_attribute
from .urlutil import resolve_url


class PlaylistError(ValueError):
    """Raised when a playlist cannot be parsed or is unsupported."""


@dataclass
class ByteRange:
    length: int
    offset: Optional[int] = None

    def resolved(self, previous_end):
        """Return (offset, length) using *previous_end* when offset is omitted."""
        start = self.offset if self.offset is not None else previous_end
        if start is None:
            start = 0
        return start, self.length

    @property
    def end(self):
        start = self.offset if self.offset is not None else 0
        return start + self.length


@dataclass
class KeyInfo:
    method: str
    uri: Optional[str] = None
    iv: Optional[bytes] = None
    keyformat: Optional[str] = None
    raw_iv: Optional[str] = None

    @property
    def encrypted(self):
        return self.method not in ("NONE", "")


@dataclass
class MapInfo:
    uri: str
    byterange: Optional[ByteRange] = None


@dataclass
class StreamVariant:
    uri: str
    bandwidth: int = 0
    average_bandwidth: Optional[int] = None
    resolution: Optional[str] = None
    codecs: Optional[str] = None
    attributes: dict = field(default_factory=dict)


@dataclass
class Segment:
    uri: str
    duration: float
    index: int
    media_sequence: int
    title: str = ""
    key: Optional[KeyInfo] = None
    byterange: Optional[ByteRange] = None
    map: Optional[MapInfo] = None
    discontinuity: bool = False
    resolved_byterange: Optional[tuple] = None


@dataclass
class MasterPlaylist:
    variants: List[StreamVariant]
    uri: str = ""
    raw: str = ""

    @property
    def is_master(self):
        return True


@dataclass
class MediaPlaylist:
    segments: List[Segment]
    uri: str = ""
    media_sequence: int = 0
    has_endlist: bool = False
    version: Optional[int] = None
    target_duration: Optional[float] = None
    maps: List[MapInfo] = field(default_factory=list)
    raw: str = ""

    @property
    def is_master(self):
        return False

    @property
    def is_fmp4(self):
        if self.maps:
            return True
        for seg in self.segments:
            path = seg.uri.split("?", 1)[0].lower()
            if path.endswith((".mp4", ".m4s", ".m4v", ".m4a", ".cmfv", ".cmfa")):
                return True
        return False


Playlist = Union[MasterPlaylist, MediaPlaylist]


def parse_attribute_list(text):
    """Parse an HLS attribute-list into a dict of strings."""
    attrs = {}
    if text is None:
        return attrs
    s = text.strip()
    i = 0
    n = len(s)
    while i < n:
        while i < n and s[i] in " \t,":
            i += 1
        if i >= n:
            break
        eq = s.find("=", i)
        if eq < 0:
            break
        name = s[i:eq].strip()
        i = eq + 1
        if i < n and s[i] == '"':
            i += 1
            j = i
            while j < n and s[j] != '"':
                j += 1
            value = s[i:j]
            i = j + 1 if j < n else j
        else:
            j = i
            while j < n and s[j] != ",":
                j += 1
            value = s[i:j].strip()
            i = j
        if name:
            attrs[name] = value
    return attrs


def parse_byterange(value):
    """Parse ``<n>[@<o>]`` into a ByteRange."""
    if value is None:
        raise PlaylistError("BYTERANGE value is empty")
    text = str(value).strip().strip('"')
    if not text:
        raise PlaylistError("BYTERANGE value is empty")
    if "@" in text:
        length_s, offset_s = text.split("@", 1)
        try:
            length = int(length_s)
            offset = int(offset_s)
        except ValueError as exc:
            raise PlaylistError("invalid BYTERANGE %r" % value) from exc
    else:
        try:
            length = int(text)
        except ValueError as exc:
            raise PlaylistError("invalid BYTERANGE %r" % value) from exc
        offset = None
    if length < 0 or (offset is not None and offset < 0):
        raise PlaylistError("BYTERANGE length/offset must be >= 0")
    return ByteRange(length=length, offset=offset)


def _split_tag(line):
    if ":" not in line:
        return line, ""
    tag, rest = line.split(":", 1)
    return tag, rest


def _parse_key(attr_text, playlist_uri):
    attrs = parse_attribute_list(attr_text)
    method = (attrs.get("METHOD") or "").upper()
    if not method:
        raise PlaylistError("EXT-X-KEY is missing METHOD")
    if method == "SAMPLE-AES" or method.startswith("SAMPLE-AES"):
        raise PlaylistError(
            "SAMPLE-AES encryption is not supported (METHOD=%s)" % method
        )
    if method not in ("NONE", "AES-128"):
        raise PlaylistError("unsupported EXT-X-KEY METHOD=%s" % method)

    keyformat = attrs.get("KEYFORMAT")
    if keyformat and keyformat.lower() != "identity":
        raise PlaylistError("unsupported EXT-X-KEY KEYFORMAT=%s" % keyformat)

    uri = attrs.get("URI")
    resolved = resolve_url(playlist_uri, uri) if uri else None
    iv = None
    raw_iv = attrs.get("IV")
    if raw_iv:
        iv = parse_iv_attribute(raw_iv)

    if method == "AES-128" and not resolved:
        raise PlaylistError("EXT-X-KEY METHOD=AES-128 requires a URI")

    if method == "NONE":
        return KeyInfo(method="NONE", uri=None, iv=None, keyformat=keyformat)

    return KeyInfo(
        method=method,
        uri=resolved,
        iv=iv,
        keyformat=keyformat,
        raw_iv=raw_iv,
    )


def _parse_map(attr_text, playlist_uri):
    attrs = parse_attribute_list(attr_text)
    uri = attrs.get("URI")
    if not uri:
        raise PlaylistError("EXT-X-MAP requires a URI")
    byterange = None
    if "BYTERANGE" in attrs:
        byterange = parse_byterange(attrs["BYTERANGE"])
    return MapInfo(uri=resolve_url(playlist_uri, uri), byterange=byterange)


def _int_or_none(value):
    if value is None or value == "":
        return None
    try:
        return int(value)
    except ValueError:
        return None


def _float_or_none(value):
    if value is None or value == "":
        return None
    try:
        return float(value)
    except ValueError:
        return None


def is_master_playlist(text):
    for raw in text.splitlines():
        line = raw.strip()
        if line.startswith("#EXT-X-STREAM-INF"):
            return True
    return False


def parse_playlist(text, base_url=""):
    """Parse playlist *text* whose URI is *base_url*."""
    if text is None:
        raise PlaylistError("playlist content is empty")
    content = text.lstrip("\ufeff")
    if "#EXTM3U" not in content:
        raise PlaylistError("not an M3U8 playlist (missing #EXTM3U)")
    if is_master_playlist(content):
        return _parse_master(content, base_url)
    return _parse_media(content, base_url)


def _parse_master(content, base_url):
    variants = []
    pending = None
    for raw in content.splitlines():
        line = raw.strip()
        if not line:
            continue
        if line.startswith("#EXT-X-STREAM-INF"):
            _, attr_text = _split_tag(line)
            pending = parse_attribute_list(attr_text)
            continue
        if line.startswith("#"):
            continue
        if pending is None:
            continue
        bandwidth = _int_or_none(pending.get("BANDWIDTH")) or 0
        variants.append(
            StreamVariant(
                uri=resolve_url(base_url, line),
                bandwidth=bandwidth,
                average_bandwidth=_int_or_none(pending.get("AVERAGE-BANDWIDTH")),
                resolution=pending.get("RESOLUTION"),
                codecs=pending.get("CODECS"),
                attributes=pending,
            )
        )
        pending = None
    if not variants:
        raise PlaylistError("master playlist has no EXT-X-STREAM-INF variants")
    return MasterPlaylist(variants=variants, uri=base_url, raw=content)


def select_best_variant(master):
    """Pick the variant with the highest BANDWIDTH (first wins ties)."""
    if not isinstance(master, MasterPlaylist):
        raise PlaylistError("select_best_variant requires a master playlist")
    if not master.variants:
        raise PlaylistError("master playlist has no variants")
    best = master.variants[0]
    for variant in master.variants[1:]:
        if variant.bandwidth > best.bandwidth:
            best = variant
    return best


def _parse_media(content, base_url):
    media_sequence = 0
    version = None
    target_duration = None
    has_endlist = False
    current_key = None
    current_map = None
    pending_duration = None
    pending_title = ""
    pending_byterange = None
    pending_discontinuity = False
    segments = []
    maps = []
    range_end_by_uri = {}
    map_range_end_by_uri = {}

    for raw in content.splitlines():
        line = raw.strip()
        if not line:
            continue

        if line.startswith("#EXT-X-MEDIA-SEQUENCE"):
            _, value = _split_tag(line)
            parsed = _int_or_none(value.strip())
            if parsed is None:
                raise PlaylistError("invalid EXT-X-MEDIA-SEQUENCE")
            media_sequence = parsed
            continue

        if line.startswith("#EXT-X-VERSION"):
            _, value = _split_tag(line)
            version = _int_or_none(value.strip())
            continue

        if line.startswith("#EXT-X-TARGETDURATION"):
            _, value = _split_tag(line)
            target_duration = _float_or_none(value.strip())
            continue

        if line.startswith("#EXT-X-ENDLIST"):
            has_endlist = True
            continue

        if line.startswith("#EXT-X-KEY"):
            _, attr_text = _split_tag(line)
            current_key = _parse_key(attr_text, base_url)
            continue

        if line.startswith("#EXT-X-MAP"):
            _, attr_text = _split_tag(line)
            current_map = _parse_map(attr_text, base_url)
            if current_map.byterange is not None:
                prev = map_range_end_by_uri.get(current_map.uri, 0)
                start, length = current_map.byterange.resolved(prev)
                map_range_end_by_uri[current_map.uri] = start + length
                current_map.byterange = ByteRange(length=length, offset=start)
            maps.append(current_map)
            continue

        if line.startswith("#EXT-X-BYTERANGE"):
            _, value = _split_tag(line)
            pending_byterange = parse_byterange(value)
            continue

        if line.startswith("#EXT-X-DISCONTINUITY") and not line.startswith(
            "#EXT-X-DISCONTINUITY-SEQUENCE"
        ):
            pending_discontinuity = True
            continue

        if line.startswith("#EXTINF"):
            _, value = _split_tag(line)
            if "," in value:
                dur_s, title = value.split(",", 1)
            else:
                dur_s, title = value, ""
            duration = _float_or_none(dur_s.strip())
            if duration is None:
                raise PlaylistError("invalid EXTINF duration: %r" % line)
            pending_duration = duration
            pending_title = title.strip()
            continue

        if line.startswith("#"):
            continue

        if pending_duration is None:
            raise PlaylistError("segment URI without EXTINF: %s" % line)

        uri = resolve_url(base_url, line)
        resolved_range = None
        if pending_byterange is not None:
            prev = range_end_by_uri.get(uri, 0)
            start, length = pending_byterange.resolved(prev)
            range_end_by_uri[uri] = start + length
            resolved_range = (start, length)
            pending_byterange = ByteRange(length=length, offset=start)

        index = len(segments)
        segments.append(
            Segment(
                uri=uri,
                duration=pending_duration,
                index=index,
                media_sequence=media_sequence + index,
                title=pending_title,
                key=current_key,
                byterange=pending_byterange,
                map=current_map,
                discontinuity=pending_discontinuity,
                resolved_byterange=resolved_range,
            )
        )
        pending_duration = None
        pending_title = ""
        pending_byterange = None
        pending_discontinuity = False

    if pending_duration is not None:
        raise PlaylistError("playlist ended with EXTINF but no segment URI")
    if not segments:
        raise PlaylistError("media playlist has no segments")

    return MediaPlaylist(
        segments=segments,
        uri=base_url,
        media_sequence=media_sequence,
        has_endlist=has_endlist,
        version=version,
        target_duration=target_duration,
        maps=maps,
        raw=content,
    )
