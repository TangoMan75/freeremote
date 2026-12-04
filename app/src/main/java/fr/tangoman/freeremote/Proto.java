package fr.tangoman.freeremote;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal protocol-buffer wire-format helper.
 *
 * <p>Only the wire types used by the Android TV Remote v2 protocol are
 * implemented. This keeps the clone free of generated code and third-party
 * protobuf runtimes.</p>
 */
final class Proto {

    /**
     * Upper bound for one framed protocol message. All Android TV Remote v2
     * messages are small; refusing larger frames avoids allocating an
     * attacker-controlled amount of memory from a length prefix.
     */
    static final int MAX_FRAME_BYTES = 1024 * 1024;

    private Proto() {
    }

    static final class Writer {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        Writer int32(int field, int value) {
            writeTag(field, 0);
            writeVarint(value);
            return this;
        }

        Writer uint64(int field, long value) {
            writeTag(field, 0);
            writeVarint(value);
            return this;
        }

        Writer string(int field, String value) {
            byte[] bytes = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
            writeTag(field, 2);
            writeVarint(bytes.length);
            out.write(bytes, 0, bytes.length);
            return this;
        }

        Writer bytes(int field, byte[] value) {
            byte[] bytes = value == null ? new byte[0] : value;
            writeTag(field, 2);
            writeVarint(bytes.length);
            out.write(bytes, 0, bytes.length);
            return this;
        }

        Writer message(int field, byte[] value) {
            return bytes(field, value);
        }

        byte[] toByteArray() {
            return out.toByteArray();
        }

        private void writeTag(int field, int wireType) {
            writeVarint(((long) field << 3) | wireType);
        }

        private void writeVarint(long value) {
            while ((value & ~0x7FL) != 0L) {
                out.write((int) ((value & 0x7FL) | 0x80L));
                value >>>= 7;
            }
            out.write((int) value);
        }
    }

    static final class Msg {
        private final Map<Integer, List<Object>> fields = new HashMap<>();

        boolean has(int field) {
            return fields.containsKey(field);
        }

        int getInt(int field, int fallback) {
            Object value = first(field);
            if (value instanceof Number) {
                return ((Number) value).intValue();
            }
            return fallback;
        }

        long getLong(int field, long fallback) {
            Object value = first(field);
            if (value instanceof Number) {
                return ((Number) value).longValue();
            }
            return fallback;
        }

        String getString(int field) {
            Object value = first(field);
            if (value instanceof byte[]) {
                return new String((byte[]) value, StandardCharsets.UTF_8);
            }
            return "";
        }

        byte[] getBytes(int field) {
            Object value = first(field);
            return value instanceof byte[] ? (byte[]) value : new byte[0];
        }

        Msg getMessage(int field) {
            Object value = first(field);
            if (value instanceof byte[]) {
                try {
                    return parse((byte[]) value);
                } catch (IOException ignored) {
                    return null;
                }
            }
            return null;
        }

        List<Msg> getMessages(int field) {
            List<Msg> result = new ArrayList<>();
            List<Object> values = fields.get(field);
            if (values != null) {
                for (Object value : values) {
                    if (value instanceof byte[]) {
                        try {
                            result.add(parse((byte[]) value));
                        } catch (IOException ignored) {
                            // Ignore malformed repeated entries.
                        }
                    }
                }
            }
            return result;
        }

        private Object first(int field) {
            List<Object> values = fields.get(field);
            return values == null || values.isEmpty() ? null : values.get(0);
        }
    }

    static Msg parse(byte[] data) throws IOException {
        Msg message = new Msg();
        int offset = 0;
        while (offset < data.length) {
            long tag = readVarint(data, offset);
            offset = varintEnd(data, offset);
            int field = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (field == 0) {
                throw new IOException("Invalid field number 0");
            }
            switch (wire) {
                case 0: {
                    long value = readVarint(data, offset);
                    offset = varintEnd(data, offset);
                    message.fields.computeIfAbsent(field, k -> new ArrayList<>()).add(value);
                    break;
                }
                case 1: {
                    if (offset + 8 > data.length) {
                        throw new EOFException();
                    }
                    long value = 0;
                    for (int i = 0; i < 8; i++) {
                        value |= ((long) (data[offset + i] & 0xFF)) << (8 * i);
                    }
                    offset += 8;
                    message.fields.computeIfAbsent(field, k -> new ArrayList<>()).add(value);
                    break;
                }
                case 2: {
                    long length = readVarint(data, offset);
                    offset = varintEnd(data, offset);
                    if (length < 0 || offset + length > data.length) {
                        throw new EOFException();
                    }
                    byte[] value = new byte[(int) length];
                    System.arraycopy(data, offset, value, 0, (int) length);
                    offset += (int) length;
                    message.fields.computeIfAbsent(field, k -> new ArrayList<>()).add(value);
                    break;
                }
                case 5: {
                    if (offset + 4 > data.length) {
                        throw new EOFException();
                    }
                    offset += 4;
                    break;
                }
                default:
                    throw new IOException("Unsupported wire type " + wire);
            }
        }
        return message;
    }

    static void writeDelimited(OutputStream out, byte[] message) throws IOException {
        writeVarint(out, message.length);
        out.write(message);
        out.flush();
    }

    static byte[] readDelimited(InputStream in) throws IOException {
        int first = in.read();
        if (first < 0) {
            return null;
        }
        int length = first & 0x7F;
        int shift = 7;
        while ((first & 0x80) != 0) {
            first = in.read();
            if (first < 0) {
                throw new EOFException();
            }
            // A 32-bit length needs at most five bytes; reject anything longer
            // before the shift overflows.
            if (shift > 28) {
                throw new IOException("Invalid varint length");
            }
            length |= (first & 0x7F) << shift;
            shift += 7;
        }
        if (length < 0 || length > MAX_FRAME_BYTES) {
            throw new IOException("Message length out of bounds: " + length);
        }
        byte[] data = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(data, offset, length - offset);
            if (read < 0) {
                throw new EOFException();
            }
            offset += read;
        }
        return data;
    }

    private static long readVarint(byte[] data, int offset) throws IOException {
        long value = 0;
        int shift = 0;
        while (true) {
            if (offset >= data.length) {
                throw new EOFException();
            }
            int b = data[offset++] & 0xFF;
            value |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
            shift += 7;
            if (shift > 63) {
                throw new IOException("Varint too long");
            }
        }
    }

    private static int varintEnd(byte[] data, int offset) throws IOException {
        while (true) {
            if (offset >= data.length) {
                throw new EOFException();
            }
            if ((data[offset++] & 0x80) == 0) {
                return offset;
            }
        }
    }

    private static void writeVarint(OutputStream out, long value) throws IOException {
        while ((value & ~0x7FL) != 0L) {
            out.write((int) ((value & 0x7FL) | 0x80L));
            value >>>= 7;
        }
        out.write((int) value);
    }
}
