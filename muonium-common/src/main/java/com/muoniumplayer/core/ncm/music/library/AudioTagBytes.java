package com.muoniumplayer.core.ncm.music.library;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** ID3、Vorbis 和 MP4 标签共用的字节读取、文本编码和终止符处理。 */
final class AudioTagBytes {
    private AudioTagBytes() {}

    static String firstTextLine(String text) {
        String cleaned = clean(text);
        int newline = cleaned.indexOf('\n');
        return newline >= 0 ? cleaned.substring(0, newline).trim() : cleaned;
    }

    static long parseLongSafe(String text) {
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException malformed) {
            return 0L;
        }
    }

    static int indexOfZero(byte[] data, int start, int end) {
        for (int index = start; index < end && index < data.length; index++) {
            if (data[index] == 0) return index;
        }
        return -1;
    }

    static int skipSingleZeroTerminator(byte[] data, int start, int end) {
        int at = indexOfZero(data, start, end);
        return at < 0 ? end : at + 1;
    }

    static int skipDoubleZeroTerminator(byte[] data, int start, int end) {
        for (int index = start; index + 1 < end; index += 2) {
            if (data[index] == 0 && data[index + 1] == 0) {
                return index + 2;
            }
        }
        return end;
    }

    static String decodeText(byte[] data, int offset, int length, int encoding) {
        if (length <= 0 || offset < 0 || offset + length > data.length) {
            return "";
        }
        Charset charset;
        switch (encoding) {
            case 1:
                charset = StandardCharsets.UTF_16;
                break;
            case 2:
                charset = StandardCharsets.UTF_16BE;
                break;
            case 3:
                charset = StandardCharsets.UTF_8;
                break;
            default:
                charset = StandardCharsets.ISO_8859_1;
                break;
        }
        return clean(new String(data, offset, length, charset));
    }

    static byte[] removeUnsynchronisation(byte[] source) {
        List<Byte> cleaned = new ArrayList<>(source.length);
        for (int read = 0; read < source.length; read++) {
            cleaned.add(source[read]);
            if ((source[read] & 0xFF) == 0xFF && read + 1 < source.length && source[read + 1] == 0) {
                read++;
            }
        }
        byte[] result = new byte[cleaned.size()];
        for (int index = 0; index < cleaned.size(); index++) {
            result[index] = cleaned.get(index);
        }
        return result;
    }

    static int synchsafeInt(byte[] bytes, int offset) {
        if (offset < 0 || offset + 4 > bytes.length) {
            return -1;
        }
        return (bytes[offset] & 0x7F) << 21 | (bytes[offset + 1] & 0x7F) << 14
                | (bytes[offset + 2] & 0x7F) << 7 | bytes[offset + 3] & 0x7F;
    }

    static int bigEndianInt(byte[] bytes, int offset) {
        if (offset < 0 || offset + 4 > bytes.length) {
            return -1;
        }
        return (bytes[offset] & 0xFF) << 24 | (bytes[offset + 1] & 0xFF) << 16
                | (bytes[offset + 2] & 0xFF) << 8 | bytes[offset + 3] & 0xFF;
    }

    static int littleEndianInt(byte[] bytes, int offset) {
        if (offset < 0 || offset + 4 > bytes.length) {
            return -1;
        }
        return bytes[offset] & 0xFF | (bytes[offset + 1] & 0xFF) << 8
                | (bytes[offset + 2] & 0xFF) << 16 | (bytes[offset + 3] & 0xFF) << 24;
    }

    static String ascii(byte[] bytes, int offset, int length) {
        if (offset < 0 || length < 0 || offset + length > bytes.length) {
            return "";
        }
        return new String(bytes, offset, length, StandardCharsets.ISO_8859_1);
    }

    static String readAtomType(RandomAccessFile input) throws IOException {
        byte[] type = new byte[4];
        input.readFully(type);
        return new String(type, StandardCharsets.ISO_8859_1);
    }

    static boolean matches(byte[] bytes, int offset, String value) {
        if (offset < 0 || offset + value.length() > bytes.length) {
            return false;
        }
        for (int index = 0; index < value.length(); index++) {
            if ((bytes[offset + index] & 0xFF) != value.charAt(index)) {
                return false;
            }
        }
        return true;
    }

    static String clean(String value) {
        return value == null ? "" : value.replace('\u0000', ' ').replace("\r\n", "\n").trim();
    }
}
