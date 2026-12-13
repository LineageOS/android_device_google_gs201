/*
 * SPDX-FileCopyrightText: The LineageOS Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lineageos.settings;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;

/**
 * Prompts dock setup (DockSetup) when the device is docked and dock setup hasn't been done.
 *
 * On stock, SystemUI (SystemUITitan) does this. AOSP SystemUI doesn't, so the dock onboarding
 * never runs.
 */
public class DockSetupStarter {
    private static final String TAG = "DockSetupStarter";

    private static final String FEATURE_COMMUNAL_MODE = "android.software.communal_mode";

    private static final ComponentName DOCK_SETUP_SERVICE = new ComponentName(
            "com.google.android.docksetup",
            "com.google.android.docksetup.services.DockSetupService");

    private static final String DOCK_SETUP_STATE = "dock_setup_state";

    // Setup types understood by DockSetupService.
    static final int SETUP_TYPE_NONE = 0;
    static final int SETUP_TYPE_INITIAL = 1;
    static final int SETUP_TYPE_RECOVERY = 2;

    // DockSetupService message asking it to show the setup prompt; arg1 is the setup type.
    private static final int MSG_SHOW_SETUP = 1;

    private static final long SHOW_SETUP_DELAY_MS = 2000;

    private static DockSetupStarter sInstance;

    private final Context mContext;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private boolean mBound;
    private int mSetupType = SETUP_TYPE_NONE;

    private final ServiceConnection mConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            Log.d(TAG, "Connected to " + name);
            final Messenger messenger = new Messenger(service);
            final int setupType = mSetupType;
            mHandler.postDelayed(() -> {
                if (!mBound) {
                    return;
                }
                try {
                    messenger.send(Message.obtain(null, MSG_SHOW_SETUP, setupType, 0));
                    Log.d(TAG, "Requested dock setup, type=" + setupType);
                } catch (RemoteException e) {
                    Log.e(TAG, "Failed to request dock setup", e);
                }
            }, SHOW_SETUP_DELAY_MS);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            Log.d(TAG, "Disconnected from " + name);
        }

        @Override
        public void onBindingDied(ComponentName name) {
            Log.w(TAG, "Binding died for " + name);
            unbind();
        }
    };

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            final boolean docked = intent.getIntExtra(Intent.EXTRA_DOCK_STATE,
                    Intent.EXTRA_DOCK_STATE_UNDOCKED) != Intent.EXTRA_DOCK_STATE_UNDOCKED;
            if (!docked) {
                unbind();
                return;
            }
            if (mBound) {
                return;
            }
            final int userId = ActivityManager.getCurrentUser();
            final int setupType = getSetupType(mContext, userId);
            if (setupType == SETUP_TYPE_NONE) {
                return;
            }
            bind(userId, setupType);
        }
    };

    private DockSetupStarter(Context context) {
        mContext = context;
    }

    public static void init(Context context) {
        if (sInstance != null) {
            return;
        }
        if (!context.getPackageManager().hasSystemFeature(FEATURE_COMMUNAL_MODE)
                || !GmsUtils.isGmsAvailable(context)) {
            return;
        }
        sInstance = new DockSetupStarter(context.getApplicationContext());
        sInstance.mContext.registerReceiver(sInstance.mReceiver,
                new IntentFilter(Intent.ACTION_DOCK_EVENT), Context.RECEIVER_EXPORTED);
    }

    /** Returns the dock setup the given user still needs, like SystemUITitan decides it. */
    static int getSetupType(Context context, int userId) {
        if (Settings.Global.getInt(context.getContentResolver(),
                Settings.Global.DEVICE_PROVISIONED, 0) == 0
                || Settings.Secure.getIntForUser(context.getContentResolver(),
                        Settings.Secure.USER_SETUP_COMPLETE, 0, userId) == 0) {
            return SETUP_TYPE_NONE;
        }
        switch (Settings.Secure.getIntForUser(context.getContentResolver(),
                DOCK_SETUP_STATE, 0, userId)) {
            case 0:
                return SETUP_TYPE_INITIAL;
            case 4:
            case 11:
                return SETUP_TYPE_RECOVERY;
            default:
                return SETUP_TYPE_NONE;
        }
    }

    private void bind(int userId, int setupType) {
        Intent intent = new Intent(Intent.ACTION_DOCK_EVENT).setComponent(DOCK_SETUP_SERVICE);
        try {
            if (mContext.bindServiceAsUser(intent, mConnection, Context.BIND_AUTO_CREATE,
                    UserHandle.of(userId))) {
                mBound = true;
                mSetupType = setupType;
                Log.d(TAG, "Bound to DockSetup for user " + userId);
                return;
            }
            mContext.unbindService(mConnection);
            Log.w(TAG, "Unable to bind to DockSetup for user " + userId);
        } catch (SecurityException e) {
            Log.e(TAG, "Failed to bind to DockSetup", e);
        }
    }

    private void unbind() {
        if (!mBound) {
            return;
        }
        mHandler.removeCallbacksAndMessages(null);
        mContext.unbindService(mConnection);
        mBound = false;
        Log.d(TAG, "Unbound from DockSetup");
    }
}
