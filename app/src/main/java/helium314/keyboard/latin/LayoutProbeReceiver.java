// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Shell-only layout probe. {@code adb shell} holds DUMP, so the signed-APK gate can ask for
 * the measured key rects without reading logcat.
 */
public final class LayoutProbeReceiver extends BroadcastReceiver {
    public static final String ACTION = "app.securekeyboard.keyboard.DUMP_LAYOUT";

    @Override
    public void onReceive(final Context context, final Intent intent) {
        final LatinIME ime = LatinIME.instanceForTest;
        final String report = ime == null ? "height=0\n" : ime.publishLayoutForProbe();
        setResultCode(report.contains("key=a ") ? 1 : 0);
        // One line: the shell prints broadcast result data without keeping newlines.
        setResultData(report.replace('\n', '|'));
    }
}
