package com.interfaz.roadview;

import android.graphics.Color;
import android.graphics.Typeface;
import android.widget.TextView;

/** Interface colors only. Detection and road warning colors have separate meanings. */
final class RoadPalette {
    static final int ACCENT = 0xffff4800;
    static final int ACTION_TEXT = 0xffae3100;
    static final int INK = 0xff201d1b;
    static final int MUTED = 0xff615b56;
    static final int SHEET = 0xfffffefd;
    static final int FLOATING = 0xf7ffffff;
    static final int WELL = 0xfff1eeeb;
    static final int PEACH = 0xffffe7da;
    static final int RULE = 0xffd7d0cb;
    static final int IDLE = 0xff88817c;

    static void buttonLabel(TextView label, boolean orange) {
        label.setTextColor(orange ? Color.WHITE : INK);
        label.setTypeface(orange ? Typeface.DEFAULT_BOLD
                : Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    private RoadPalette() {}
}
