"""URL resolution helpers for HLS playlists (RFC 3986 / RFC 8216)."""

from urllib.parse import urljoin, urlparse


def resolve_url(base, ref):
    """Resolve *ref* against playlist *base*.

    Supports absolute http(s) URLs, protocol-relative ``//host/path``,
    root-relative ``/path``, and relative paths. Query strings on *ref*
    are preserved.
    """
    if ref is None:
        raise ValueError("URL reference is empty")
    ref = str(ref).strip()
    if not ref:
        raise ValueError("URL reference is empty")

    if ref.startswith("//"):
        scheme = urlparse(base).scheme if base else ""
        if not scheme:
            scheme = "https"
        return scheme + ":" + ref

    if not base:
        return ref
    return urljoin(base, ref)


def origin_of(url):
    """Return ``scheme://host[:port]`` for *url*."""
    parsed = urlparse(url)
    if not parsed.scheme or not parsed.netloc:
        return ""
    return parsed.scheme + "://" + parsed.netloc
