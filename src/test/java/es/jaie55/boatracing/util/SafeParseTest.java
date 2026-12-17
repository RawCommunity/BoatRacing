package es.jaie55.boatracing.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SafeParseTest {

    @Test
    void integerParsingRejectsOverflowAndOutOfRange() {
        assertEquals(5, SafeParse.intInRange("5", 1, 50));
        assertEquals(-5, SafeParse.intInRange(" -5 ", -10, 10));
        assertNull(SafeParse.intInRange("0", 1, 50));
        assertNull(SafeParse.intInRange("51", 1, 50));
        assertNull(SafeParse.intInRange("999999999999999999999", 1, 50));
        assertNull(SafeParse.intInRange("abc", 1, 50));
        assertNull(SafeParse.intInRange("5.0", 1, 50));
    }

    @Test
    void longParsingRejectsOverflowAndOutOfRange() {
        assertEquals(86_400L, SafeParse.longInRange("86400", 10L, 86_400L));
        assertNull(SafeParse.longInRange("999999999999999999999", 10L, 86_400L));
        assertNull(SafeParse.longInRange("9", 10L, 86_400L));
        assertNull(SafeParse.longInRange("10.5", 10L, 86_400L));
    }

    @Test
    void doubleParsingRejectsNonFiniteAndOutOfRange() {
        assertEquals(1.5, SafeParse.finiteDoubleInRange("1.5", -5.0, 5.0));
        assertEquals(-5.0, SafeParse.finiteDoubleInRange("-5", -5.0, 5.0));
        assertNull(SafeParse.finiteDoubleInRange("NaN", -5.0, 5.0));
        assertNull(SafeParse.finiteDoubleInRange("Infinity", -5.0, 5.0));
        assertNull(SafeParse.finiteDoubleInRange("-Infinity", -5.0, 5.0));
        assertNull(SafeParse.finiteDoubleInRange("1e309", -10_000.0, 10_000.0));
        assertNull(SafeParse.finiteDoubleInRange("5.01", -5.0, 5.0));
        assertNull(SafeParse.finiteDoubleInRange("", -5.0, 5.0));
    }

    @Test
    void clampFiniteFallsBackForInvalidValues() {
        assertEquals(30L, SafeParse.clampFinite(Long.MIN_VALUE, 10L, 86_400L, 30L));
        assertEquals(50L, SafeParse.clampFinite(50L, 10L, 86_400L, 30L));
        assertEquals(86_400L, SafeParse.clampFinite(999_999L, 10L, 86_400L, 30L));
        assertEquals(3.0, SafeParse.clampFinite(Double.NaN, 0.5, 16.0, 3.0));
        assertEquals(16.0, SafeParse.clampFinite(99.0, 0.5, 16.0, 3.0));
    }
}
