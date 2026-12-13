/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.settings;

import android.content.Context;
import android.content.pm.PackageManager;

class GmsUtils {
    private static final String GMS_PACKAGE = "com.google.android.gms";

    /** Returns whether Google Play services is installed and enabled. */
    static boolean isGmsAvailable(Context context) {
        try {
            return context.getPackageManager().getApplicationInfo(GMS_PACKAGE, 0).enabled;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
