package com.flottest.com;

import static org.junit.Assert.*;

import org.junit.Test;

public class WindowGeometryTest {
    @Test public void firstWindowMatchesScreenshotOn720x1600() {
        int w = Math.round(720 * WindowGeometry.START_W_FRAC), h = Math.round(1600 * WindowGeometry.START_H_FRAC);
        assertEquals(540, w);
        assertEquals(834, h);
        int[] p = WindowGeometry.spawn(0, 720, 1600, w, h, 56);
        assertEquals(31, p[0]);
        assertEquals(73, p[1]);
    }

    @Test public void laterWindowsStepRightAndDownAndStayOnScreen() {
        int w = 540, h = 834;
        for (int i = 0; i < 12; i++) {
            int[] p = WindowGeometry.spawn(i, 720, 1600, w, h, 56);
            assertTrue(p[0] >= 31 && p[1] >= 73);
            assertTrue("right edge", p[0] + w <= 720);
            assertTrue("bottom edge", p[1] + h <= 1600);
        }
        int[] a = WindowGeometry.spawn(0, 720, 1600, w, h, 56), b = WindowGeometry.spawn(1, 720, 1600, w, h, 56);
        assertEquals(a[0] + 56, b[0]);
        assertEquals(a[1] + 56, b[1]);
    }

    @Test public void smallScreenNeverGoesNegative() {
        int[] p = WindowGeometry.spawn(3, 300, 500, 540, 834, 56);
        assertTrue(p[0] >= 0 && p[1] >= 0);
    }
}
