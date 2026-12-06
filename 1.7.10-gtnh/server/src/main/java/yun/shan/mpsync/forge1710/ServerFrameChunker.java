package yun.shan.mpsync.forge1710;

import yun.shan.mpsync.net.Proto;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 与客户端 {@code FrameChunker} 对称的 1.7.10 CustomPayload 透明分片器。
 */
final class ServerFrameChunker {

    static final int CHUNK_LIMIT = 30_000;
    private static final int HEADER_SIZE = 12;
    private static final byte M0 = (byte) 0xFF;
    private static final byte M1 = 'M';
    private static final byte M2 = 'P';
    private static final byte M3 = 'C';
    private static final long STALE_NANOS = 30_000_000_000L;
    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);

    private ServerFrameChunker() {
    }

    static List<byte[]> split(byte[] frame) {
        List<byte[]> out = new ArrayList<>();
        if (frame == null || frame.length == 0) return out;
        if (frame.length <= CHUNK_LIMIT) {
            out.add(frame);
            return out;
        }
        int sliceMax = CHUNK_LIMIT - HEADER_SIZE;
        int total = (frame.length + sliceMax - 1) / sliceMax;
        int msgId = NEXT_ID.getAndIncrement();
        for (int i = 0; i < total; i++) {
            int offset = i * sliceMax;
            int len = Math.min(sliceMax, frame.length - offset);
            byte[] packet = new byte[HEADER_SIZE + len];
            packet[0] = M0;
            packet[1] = M1;
            packet[2] = M2;
            packet[3] = M3;
            packet[4] = (byte) (msgId >>> 24);
            packet[5] = (byte) (msgId >>> 16);
            packet[6] = (byte) (msgId >>> 8);
            packet[7] = (byte) msgId;
            packet[8] = (byte) (i >>> 8);
            packet[9] = (byte) i;
            packet[10] = (byte) (total >>> 8);
            packet[11] = (byte) total;
            System.arraycopy(frame, offset, packet, HEADER_SIZE, len);
            out.add(packet);
        }
        return out;
    }

    static final class Reassembler {
        private static final class Entry {
            final byte[][] parts;
            int received;
            int totalBytes;
            long updatedAt = System.nanoTime();

            Entry(int total) {
                this.parts = new byte[total][];
            }
        }

        private final Map<Integer, Entry> inflight = new ConcurrentHashMap<>();

        byte[] accept(byte[] raw) {
            if (raw == null || raw.length == 0) return null;
            if (raw.length < HEADER_SIZE
                    || raw[0] != M0 || raw[1] != M1 || raw[2] != M2 || raw[3] != M3) {
                return raw;
            }
            int msgId = ((raw[4] & 0xFF) << 24) | ((raw[5] & 0xFF) << 16)
                    | ((raw[6] & 0xFF) << 8) | (raw[7] & 0xFF);
            int index = ((raw[8] & 0xFF) << 8) | (raw[9] & 0xFF);
            int total = ((raw[10] & 0xFF) << 8) | (raw[11] & 0xFF);
            if (total <= 0 || total > 64 || index < 0 || index >= total) return null;
            pruneStale();
            Entry e = inflight.computeIfAbsent(msgId, k -> new Entry(total));
            synchronized (e) {
                if (e.parts.length != total) {
                    inflight.remove(msgId);
                    return null;
                }
                int sliceLen = raw.length - HEADER_SIZE;
                if (e.parts[index] == null) {
                    byte[] slice = new byte[sliceLen];
                    System.arraycopy(raw, HEADER_SIZE, slice, 0, sliceLen);
                    e.parts[index] = slice;
                    e.received++;
                    e.totalBytes += sliceLen;
                    e.updatedAt = System.nanoTime();
                    if (e.totalBytes > Proto.MAX_FRAME) {
                        inflight.remove(msgId);
                        return null;
                    }
                }
                if (e.received < total) return null;
                inflight.remove(msgId);
                byte[] full = new byte[e.totalBytes];
                int pos = 0;
                for (byte[] part : e.parts) {
                    if (part == null) return null;
                    System.arraycopy(part, 0, full, pos, part.length);
                    pos += part.length;
                }
                return full;
            }
        }

        private void pruneStale() {
            if (inflight.size() < 8) return;
            long now = System.nanoTime();
            inflight.entrySet().removeIf(en -> now - en.getValue().updatedAt > STALE_NANOS);
        }
    }
}
