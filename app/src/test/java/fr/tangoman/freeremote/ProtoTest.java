package fr.tangoman.freeremote;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;

public final class ProtoTest {

    @Test
    public void delimitedMessageRoundTrips() throws Exception {
        byte[] message = new Proto.Writer()
                .int32(1, 42)
                .string(2, "hello")
                .toByteArray();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Proto.writeDelimited(out, message);

        assertArrayEquals(message,
                Proto.readDelimited(new ByteArrayInputStream(out.toByteArray())));
    }

    @Test
    public void emptyStreamReturnsNull() throws Exception {
        assertNull(Proto.readDelimited(new ByteArrayInputStream(new byte[0])));
    }

    @Test(expected = IOException.class)
    public void oversizedFrameIsRejectedBeforeAllocation() throws Exception {
        Proto.readDelimited(new ByteArrayInputStream(
                varint(Proto.MAX_FRAME_BYTES + 1L)));
    }

    @Test(expected = IOException.class)
    public void truncatedFrameIsRejected() throws Exception {
        byte[] bytes = new byte[] {(byte) 0x05, 0x0a};
        Proto.readDelimited(new ByteArrayInputStream(bytes));
    }

    @Test
    public void parsesScalarFields() throws Exception {
        byte[] data = new Proto.Writer()
                .int32(1, 300)
                .string(2, "héllo")
                .toByteArray();

        Proto.Msg message = Proto.parse(data);

        assertEquals(300, message.getInt(1, -1));
        assertEquals("héllo", message.getString(2));
        assertEquals(-1, message.getInt(9, -1));
    }

    @Test
    public void parsesNestedMessages() throws Exception {
        byte[] inner = new Proto.Writer().int32(1, 42).toByteArray();
        byte[] outer = new Proto.Writer().message(3, inner).toByteArray();

        Proto.Msg nested = Proto.parse(outer).getMessage(3);

        assertNotNull(nested);
        assertEquals(42, nested.getInt(1, 0));
    }

    @Test(expected = IOException.class)
    public void rejectsFieldNumberZero() throws Exception {
        Proto.parse(new byte[] {0x00, 0x01});
    }

    @Test(expected = IOException.class)
    public void rejectsUnsupportedWireType() throws Exception {
        Proto.parse(new byte[] {0x0B}); // field 1, wire type 3 (group)
    }

    @Test(expected = EOFException.class)
    public void rejectsTruncatedLengthDelimitedField() throws Exception {
        Proto.parse(new byte[] {0x0A, 0x05, 0x00}); // declares 5 bytes, has 1
    }

    @Test(expected = IOException.class)
    public void rejectsOverlongLengthVarint() throws Exception {
        Proto.readDelimited(new ByteArrayInputStream(new byte[] {
                (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80,
                (byte) 0x80, 0x01}));
    }

    private static byte[] varint(long value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while ((value & ~0x7FL) != 0L) {
            out.write((int) ((value & 0x7FL) | 0x80L));
            value >>>= 7;
        }
        out.write((int) value);
        return out.toByteArray();
    }
}
