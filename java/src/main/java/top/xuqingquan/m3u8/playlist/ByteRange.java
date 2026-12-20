package top.xuqingquan.m3u8.playlist;

import java.util.Objects;

/**
 * HLS {@code EXT-X-BYTERANGE} / MAP {@code BYTERANGE} value: {@code length[@offset]}.
 */
public final class ByteRange {
    private final long length;
    private final Long offset;

    public ByteRange(long length, Long offset) {
        if (length < 0) {
            throw new IllegalArgumentException("byte-range length must be >= 0");
        }
        if (offset != null && offset < 0) {
            throw new IllegalArgumentException("byte-range offset must be >= 0");
        }
        this.length = length;
        this.offset = offset;
    }

    public long getLength() {
        return length;
    }

    /**
     * Explicit offset, or {@code null} when the range continues the previous sub-range of the same URI.
     */
    public Long getOffset() {
        return offset;
    }

    public boolean hasExplicitOffset() {
        return offset != null;
    }

    public ByteRange withOffset(long resolvedOffset) {
        return new ByteRange(length, resolvedOffset);
    }

    public long resolvedOffset() {
        if (offset == null) {
            throw new IllegalStateException("byte-range offset has not been resolved");
        }
        return offset;
    }

    /**
     * Inclusive HTTP Range end byte.
     */
    public long inclusiveEnd() {
        return resolvedOffset() + length - 1;
    }

    public String toHttpRangeHeader() {
        return "bytes=" + resolvedOffset() + "-" + inclusiveEnd();
    }

    public static ByteRange parse(String raw) {
        if (raw == null) {
            throw new PlaylistException("empty BYTERANGE");
        }
        String value = raw.trim();
        if (value.startsWith("\"") && value.endsWith("\"") && value.length() >= 2) {
            value = value.substring(1, value.length() - 1).trim();
        }
        int at = value.indexOf('@');
        try {
            if (at < 0) {
                return new ByteRange(Long.parseLong(value), null);
            }
            long length = Long.parseLong(value.substring(0, at).trim());
            long offset = Long.parseLong(value.substring(at + 1).trim());
            return new ByteRange(length, offset);
        } catch (NumberFormatException e) {
            throw new PlaylistException("invalid BYTERANGE: " + raw, e);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ByteRange)) {
            return false;
        }
        ByteRange byteRange = (ByteRange) o;
        return length == byteRange.length && Objects.equals(offset, byteRange.offset);
    }

    @Override
    public int hashCode() {
        return Objects.hash(length, offset);
    }

    @Override
    public String toString() {
        return offset == null ? Long.toString(length) : length + "@" + offset;
    }
}
