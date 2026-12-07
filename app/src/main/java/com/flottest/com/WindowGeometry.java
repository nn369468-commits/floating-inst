package com.flottest.com;

/** Where a new floating window appears. Pure arithmetic so it can be unit-tested. */
final class WindowGeometry {
    private WindowGeometry() {}

    // Measured from the owner's 720x1600 screenshot: window left 31, top 73, width 540, height about 834.
    static final float START_X_FRAC = 31f / 720f;
    static final float START_Y_FRAC = 73f / 1600f;
    static final float START_W_FRAC = 540f / 720f;   // 0.75
    static final float START_H_FRAC = 834f / 1600f;  // about 0.52

    /** Top-left for the window at position index (0 = first open window), kept fully on screen. */
    static int[] spawn(int index, int screenW, int screenH, int w, int h, int step) {
        int x0 = Math.round(screenW * START_X_FRAC);
        int y0 = Math.round(screenH * START_Y_FRAC);
        int maxK = Math.min((screenW - w - x0) / Math.max(1, step), (screenH - h - y0) / Math.max(1, step));
        if (maxK < 0) maxK = 0;
        int k = index % (maxK + 1);
        int x = Math.max(0, Math.min(x0 + k * step, Math.max(0, screenW - w)));
        int y = Math.max(0, Math.min(y0 + k * step, Math.max(0, screenH - h)));
        return new int[]{x, y};
    }
}
