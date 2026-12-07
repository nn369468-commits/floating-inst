package com.flottest.com;

import android.content.Context;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Builds the tab chips shown under the address bar. Pure view code so it can be rendered in tests. */
final class TabStrip {
    interface Listener {
        void onSelect(int index);
        void onClose(int index);
    }

    private TabStrip() {}

    /** Chip label: page title, else host, else "new tab". */
    static String label(Context ctx, String title, String url) {
        if (title != null && !title.isEmpty()) return title;
        if (url != null && !url.isEmpty()) {
            String h = Uri.parse(url).getHost();
            if (h != null) return h;
        }
        return ctx.getString(R.string.new_tab);
    }

    /** Returns the active chip (so the caller can scroll to it). */
    static View bind(Context ctx, LinearLayout strip, String[] labels, int active,
                     float density, Listener l) {
        strip.removeAllViews();
        View activeChip = null;
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            boolean on = i == active;
            LinearLayout chip = new LinearLayout(ctx);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            chip.setBackgroundResource(on ? R.drawable.bg_tab_active : R.drawable.bg_tab);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, (int) (30 * density));
            clp.setMarginEnd((int) (4 * density));
            chip.setLayoutParams(clp);

            TextView label = new TextView(ctx);
            label.setText(labels[i]);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            label.setMaxWidth((int) (120 * density));
            label.setTextSize(12);
            label.setTextColor(ctx.getResources().getColor(on ? R.color.text : R.color.text_dim));
            chip.addView(label);

            if (labels.length > 1) {
                chip.setPadding((int) (10 * density), 0, (int) (4 * density), 0);
                TextView x = new TextView(ctx);
                x.setText("\u2715");
                x.setTextSize(12);
                x.setGravity(Gravity.CENTER);
                x.setTextColor(ctx.getResources().getColor(R.color.text_dim));
                x.setLayoutParams(new LinearLayout.LayoutParams(
                        (int) (26 * density), LinearLayout.LayoutParams.MATCH_PARENT));
                x.setContentDescription("close tab");
                if (l != null) x.setOnClickListener(v -> l.onClose(idx));
                chip.addView(x);
            } else {
                chip.setPadding((int) (10 * density), 0, (int) (10 * density), 0);
            }
            if (l != null) chip.setOnClickListener(v -> l.onSelect(idx));
            strip.addView(chip);
            if (on) activeChip = chip;
        }
        return activeChip;
    }
}
