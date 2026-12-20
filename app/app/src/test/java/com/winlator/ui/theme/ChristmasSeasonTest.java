package com.winlator.ui.theme;

import org.junit.Test;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ChristmasSeasonTest {
    private static Calendar at(int year, int month1To12, int day, int hour, int minute) {
        Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
        calendar.clear();
        calendar.set(year, month1To12 - 1, day, hour, minute, 0);
        return calendar;
    }

    @Test public void inactiveBeforeSeason() {
        assertFalse(ChristmasSeason.INSTANCE.isActive(at(2026, 12, 22, 23, 59)));
        assertFalse(ChristmasSeason.INSTANCE.isActive(at(2026, 12, 1, 12, 0)));
    }

    @Test public void activeFromStartOfDecember23() {
        assertTrue(ChristmasSeason.INSTANCE.isActive(at(2026, 12, 23, 0, 0)));
        assertTrue(ChristmasSeason.INSTANCE.isActive(at(2026, 12, 23, 12, 0)));
    }

    @Test public void activeThroughChristmasAndNewYear() {
        assertTrue(ChristmasSeason.INSTANCE.isActive(at(2026, 12, 25, 18, 30)));
        assertTrue(ChristmasSeason.INSTANCE.isActive(at(2026, 12, 31, 23, 59)));
        assertTrue(ChristmasSeason.INSTANCE.isActive(at(2027, 1, 1, 0, 0)));
        assertTrue(ChristmasSeason.INSTANCE.isActive(at(2027, 1, 1, 23, 59)));
    }

    @Test public void inactiveAfterSeason() {
        assertFalse(ChristmasSeason.INSTANCE.isActive(at(2027, 1, 2, 0, 0)));
        assertFalse(ChristmasSeason.INSTANCE.isActive(at(2027, 1, 5, 12, 0)));
    }

    @Test public void notRecurringInOtherYears() {
        assertFalse(ChristmasSeason.INSTANCE.isActive(at(2025, 12, 25, 12, 0)));
        assertFalse(ChristmasSeason.INSTANCE.isActive(at(2027, 12, 25, 12, 0)));
        assertFalse(ChristmasSeason.INSTANCE.isActive(at(2028, 1, 1, 12, 0)));
    }

    @Test public void dayKeyUsesLocalDateFields() {
        assertEquals("2026-12-23", ChristmasSeason.INSTANCE.dayKey(at(2026, 12, 23, 5, 0)));
        assertEquals("2027-01-01", ChristmasSeason.INSTANCE.dayKey(at(2027, 1, 1, 23, 0)));
    }
}
