package com.larv.ide.ui.view;

import android.content.Context;
import android.provider.Settings;

/**
 * Animation policy for the agent UI.
 *
 * <p>Respects the system animator scale: when the user (or a battery saver)
 * turns animations off, decorative motion is skipped entirely. This matters on
 * low-end devices as much as it matters for accessibility.
 */
public final class Motion {

    private Motion() {
    }

    public static boolean reduced(Context context) {
        if (context == null) return false;
        try {
            return Settings.Global.getFloat(context.getContentResolver(),
                Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f;
        } catch (Exception e) {
            return false;
        }
    }

    public static long duration(Context context, long millis) {
        return reduced(context) ? 0 : millis;
    }
}
