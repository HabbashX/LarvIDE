package com.larv.ide.ui;

import android.app.Activity;
import android.content.Context;

import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

/**
 * Hides the Android navigation bar (back / home / recents) so the IDE uses the
 * whole screen. The bar can always be revealed with an edge swipe; Android
 * does not let an app disable that permanently.
 */
public final class ImmersiveMode {

    public static final String PREF_HIDE_NAV = "hideNavigationBar";

    private ImmersiveMode() {
    }

    /** Applies the user's choice; safe to call on every focus change. */
    public static void apply(Activity activity) {
        if (activity == null) return;
        boolean hide = activity.getSharedPreferences("larv_ide", Context.MODE_PRIVATE)
            .getBoolean(PREF_HIDE_NAV, true);
        WindowInsetsControllerCompat controller =
            WindowCompat.getInsetsController(activity.getWindow(), activity.getWindow().getDecorView());
        if (hide) {
            controller.hide(WindowInsetsCompat.Type.navigationBars());
            controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            controller.show(WindowInsetsCompat.Type.navigationBars());
        }
    }
}
