package com.medqueue.identity.infrastructure;

import java.nio.CharBuffer;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BootstrapConsoleTest {
    @Test
    void submitsExactCharactersAndClearsTheTerminalArrayAfterUse() {
        String fixture = " " + UUID.randomUUID() + " ";
        char[] input = fixture.toCharArray();
        assertTrue(BootstrapConsole.submit(input, value -> {
            assertInstanceOf(CharBuffer.class, value);
            return fixture.contentEquals(value);
        }));
        assertTrue(Arrays.equals(new char[input.length], input));
    }

    @Test
    void clearsRejectedInputAndStopsOnEndOfInput() {
        char[] input = UUID.randomUUID().toString().toCharArray();
        assertThrows(IllegalArgumentException.class, () -> BootstrapConsole.submit(input, value -> {
            throw new IllegalArgumentException();
        }));
        assertTrue(Arrays.equals(new char[input.length], input));
        assertThrows(IllegalStateException.class, () -> BootstrapConsole.submit(null, value -> fail()));
    }
}
