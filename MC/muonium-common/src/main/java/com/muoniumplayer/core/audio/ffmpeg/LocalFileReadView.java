package com.muoniumplayer.core.audio.ffmpeg;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** A seekable native file view excluding recognized trailing metadata, never a codec decoder. */
public record LocalFileReadView(Path path, long endExclusive) {
    private static final int ID3V1_BYTES = 128;
    private static final int MIN_PADDED_TAG_BYTES = 24;
    /** QQ 音乐无损 FLAC 的尾部标签：f0 00 ff 0f ... 0e 55 ff f0（实测 15/30 字节）。 */
    private static final byte[] QQ_TRAILER_HEAD = {(byte) 0xF0, 0x00, (byte) 0xFF, 0x0F};
    private static final byte[] QQ_TRAILER_TAIL = {0x0E, 0x55, (byte) 0xFF, (byte) 0xF0};
    private static final int QQ_TRAILER_MIN_BYTES = 12;
    private static final int QQ_TRAILER_MAX_BYTES = ID3V1_BYTES;

    /**
     * Recognizes complete ID3v1 text fields, or the legacy padding-only truncated TAG tail,
     * or QQ Music's lossless FLAC trailer. Other trailing bytes remain visible to FFmpeg and
     * its strict decoding/error checks. Called only after libavformat has identified the
     * actual raw FLAC demuxer.
     */
    public static LocalFileReadView excludingTrailingTag(Path path, CancellationToken cancellation) throws IOException {
        cancellation.throwIfCancelled();
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            long size = channel.size();
            if (size <= MIN_PADDED_TAG_BYTES) return null;
            int count = (int) Math.min(size, ID3V1_BYTES);
            byte[] tail = new byte[count];
            ByteBuffer bytes = ByteBuffer.wrap(tail);
            long position = size - count;
            int emptyReads = 0;
            while (bytes.hasRemaining()) {
                cancellation.throwIfCancelled();
                int read = channel.read(bytes, position + bytes.position());
                if (read < 0) throw new EOFException("Audio file changed while reading trailing metadata");
                if (read == 0 && ++emptyReads > 3) throw new IOException("Cannot read audio trailing metadata");
                if (read > 0) emptyReads = 0;
            }
            if (channel.size() != size) throw new IOException("Audio file size changed while reading trailing metadata");
            cancellation.throwIfCancelled();
            if (size > ID3V1_BYTES && count == ID3V1_BYTES && marker(tail, 0) && completeTagFields(tail)) {
                return new LocalFileReadView(path, size - ID3V1_BYTES);
            }
            for (int offset = 0; offset <= count - MIN_PADDED_TAG_BYTES; offset++) {
                int length = count - offset;
                if (length < ID3V1_BYTES && marker(tail, offset) && paddingOnly(tail, offset + 3)) {
                    return position + offset > 0 ? new LocalFileReadView(path, position + offset) : null;
                }
            }
            int qqOffset = qqTrailerOffset(tail, count);
            return qqOffset >= 0 && position + qqOffset > 0
                    ? new LocalFileReadView(path, position + qqOffset) : null;
        }
    }

    private static boolean marker(byte[] tail, int offset) {
        return tail[offset] == 'T' && tail[offset + 1] == 'A' && tail[offset + 2] == 'G';
    }

    /**
     * QQ 音乐无损 FLAC 在最后一个音频帧后追加的标签。它和末帧落在同一个 demux 包里，
     * 解码器解完全部 STREAMINFO 样本后会因这段标签报 INVALIDDATA；把视图截到标签之前，
     * FFmpeg 只看到完整音频。头部、尾部标记同时匹配才剔除，避免误伤普通尾部数据。
     */
    private static int qqTrailerOffset(byte[] tail, int count) {
        int found = -1;
        for (int offset = 0; offset + QQ_TRAILER_MIN_BYTES <= count; offset++) {
            int length = count - offset;
            if (length > QQ_TRAILER_MAX_BYTES) continue;
            if (!matches(tail, offset, QQ_TRAILER_HEAD)) continue;
            if (!matches(tail, count - QQ_TRAILER_TAIL.length, QQ_TRAILER_TAIL)) continue;
            found = offset;
        }
        return found;
    }

    private static boolean matches(byte[] data, int offset, byte[] pattern) {
        if (offset < 0 || offset + pattern.length > data.length) return false;
        for (int i = 0; i < pattern.length; i++) {
            if (data[offset + i] != pattern[i]) return false;
        }
        return true;
    }

    private static boolean paddingOnly(byte[] tail, int offset) {
        for (int i = offset; i < tail.length; i++) if (tail[i] != 0 && tail[i] != ' ') return false;
        return true;
    }
    private static boolean completeTagFields(byte[] tail) {
        // 30-byte title/artist/album, four-byte year, 30-byte comment, one-byte genre.
        // The v1.1 comment terminator/track and the genre are allowed to be binary.
        for (int i = 3; i < 127; i++) {
            if (i == 126 && tail[125] == 0) continue;
            int value = tail[i] & 0xff;
            if (value != 0 && value < 0x20) return false;
            if (i >= 93 && i <= 96 && value != 0 && value != ' ' && (value < '0' || value > '9')) return false;
        }
        return true;
    }

    public String location() {
        // FFmpeg 8.1.2 doc/protocols.texi and avio.c's subfile-only inline option parser.
        // Explicit file: keeps drive letters, spaces, commas and Unicode inside a file URL.
        return "subfile,,start,0,end," + endExclusive + ",,:file:" + path.toAbsolutePath();
    }
}
