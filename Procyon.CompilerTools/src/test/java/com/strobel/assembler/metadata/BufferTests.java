package com.strobel.assembler.metadata;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.UTFDataFormatException;
import java.nio.BufferUnderflowException;
import java.util.Arrays;

import static org.junit.Assert.*;

public class BufferTests {
    @Test
    public void matchesJavaPrimitiveEncoding() throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (final DataOutputStream output = new DataOutputStream(bytes)) {
            output.writeByte(255);
            output.writeShort(-12345);
            output.writeInt(Integer.MIN_VALUE);
            output.writeLong(Long.MAX_VALUE);
            output.writeFloat(-12.75f);
            output.writeDouble(Double.NEGATIVE_INFINITY);
        }
        final Buffer buffer = new Buffer(0);
        buffer.writeByte(255).writeShort(-12345).writeInt(Integer.MIN_VALUE)
            .writeLong(Long.MAX_VALUE).writeFloat(-12.75f).writeDouble(Double.NEGATIVE_INFINITY);
        buffer.flip();
        assertArrayEquals(bytes.toByteArray(), Arrays.copyOf(buffer.array(), buffer.size()));
        assertEquals(255, buffer.readUnsignedByte());
        assertEquals(-12345, buffer.readShort());
        assertEquals(Integer.MIN_VALUE, buffer.readInt());
        assertEquals(Long.MAX_VALUE, buffer.readLong());
        assertEquals(-12.75f, buffer.readFloat(), 0.0f);
        assertEquals(Double.NEGATIVE_INFINITY, buffer.readDouble(), 0.0d);
        assertThrows(BufferUnderflowException.class, buffer::readByte);
    }

    @Test
    public void matchesJavaModifiedUtfEncoding() throws IOException {
        for (final String value : Arrays.asList("", "plain ASCII", "a\u0000b", "\u007f\u0080\u07ff\u0800",
            "caf\u00e9", "\u4e2d\u6587", "\ud83d\ude00")) {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (final DataOutputStream output = new DataOutputStream(bytes)) {
                output.writeUTF(value);
            }
            final Buffer buffer = new Buffer(1);
            buffer.writeUtf8(value);
            buffer.flip();
            assertArrayEquals(bytes.toByteArray(), Arrays.copyOf(buffer.array(), buffer.size()));
            assertEquals(value, buffer.readUtf8());
            assertEquals(buffer.size(), buffer.position());
        }
    }

    @Test
    public void rejectsTruncatedModifiedUtfPayload() throws IOException {
        final byte[] truncated = {0, 3, 'a', 'b'};
        try (final DataInputStream input = new DataInputStream(new ByteArrayInputStream(truncated))) {
            assertThrows(EOFException.class, input::readUTF);
        }
        final Buffer buffer = new Buffer(truncated);
        assertThrows(BufferUnderflowException.class, buffer::readUtf8);
    }

    @Test
    public void rejectsMalformedModifiedUtfSequences() throws IOException {
        final byte[][] malformed = {
            {0, 1, (byte) 0xc2},
            {0, 2, (byte) 0xc2, 'a'},
            {0, 2, (byte) 0xe1, (byte) 0x80},
            {0, 3, (byte) 0xe1, 'a', (byte) 0x80},
            {0, 3, (byte) 0xe1, (byte) 0x80, 'a'},
            {0, 1, (byte) 0x80},
            {0, 3, (byte) 0xf0, (byte) 0x80, (byte) 0x80}
        };
        for (final byte[] bytes : malformed) {
            try (final DataInputStream input = new DataInputStream(new ByteArrayInputStream(bytes))) {
                assertThrows(UTFDataFormatException.class, input::readUTF);
            }
            final Buffer buffer = new Buffer(bytes);
            assertThrows(IllegalStateException.class, buffer::readUtf8);
        }
    }

    @Test
    public void acceptsMaximumModifiedUtfLength() throws IOException {
        for (final String value : Arrays.asList(repeated('a', 65535), repeated('\u0800', 21845),
            repeated('\u0080', 32767) + "a")) {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (final DataOutputStream output = new DataOutputStream(bytes)) {
                output.writeUTF(value);
            }
            final Buffer buffer = new Buffer(0);
            buffer.writeUtf8(value);
            buffer.flip();
            assertEquals(65537, buffer.size());
            assertArrayEquals(bytes.toByteArray(), Arrays.copyOf(buffer.array(), buffer.size()));
            assertEquals(value, buffer.readUtf8());
        }
    }

    @Test
    public void rejectsOversizedModifiedUtfWithoutChangingBuffer() throws IOException {
        final String[] oversized = {repeated('a', 65536), repeated('\u0800', 21846),
            repeated('\u0000', 32768)};
        for (final String value : oversized) {
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (final DataOutputStream output = new DataOutputStream(bytes)) {
                assertThrows(UTFDataFormatException.class, () -> output.writeUTF(value));
            }
            final Buffer buffer = new Buffer(1);
            buffer.writeByte(42);
            assertThrows(IllegalArgumentException.class, () -> buffer.writeUtf8(value));
            assertEquals(1, buffer.position());
            assertEquals(1, buffer.size());
            buffer.flip();
            assertEquals(42, buffer.readUnsignedByte());
        }
    }

    private static String repeated(final char value, final int length) {
        final char[] characters = new char[length];
        Arrays.fill(characters, value);
        return new String(characters);
    }

    @Test
    public void supportsPartialReadsAndCursorReset() {
        final Buffer buffer = new Buffer(new byte[]{1, 2, 3});
        final byte[] destination = new byte[5];
        assertEquals(0, buffer.read(destination, 0, 0));
        assertEquals(3, buffer.read(destination, 1, 4));
        assertArrayEquals(new byte[]{0, 1, 2, 3, 0}, destination);
        assertEquals(-1, buffer.read(destination, 0, 1));
        buffer.position(0);
        buffer.advance(2);
        assertEquals(3, buffer.readByte());
        assertThrows(BufferUnderflowException.class, () -> buffer.advance(1));
        assertThrows(BufferUnderflowException.class, () -> buffer.position(4));
        buffer.reset(0);
        assertEquals(0, buffer.size());
        assertEquals(0, buffer.position());
        buffer.putByteArray(new byte[]{4, 5, 6}, 1, 2);
        buffer.flip();
        assertEquals(5, buffer.readByte());
        assertEquals(6, buffer.readByte());
    }
}
