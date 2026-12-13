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
import android.os.UserHandle;
import android.util.Log;

/**
 * Keeps the Cast receiver (MediaShell) bound while the device is docked.
 *
 * On stock, SystemUI (SystemUITitan) holds this binding. AOSP SystemUI doesn't, so without it
 * MediaShell is never started and gets frozen as a cached process, which breaks casting.
 */
public class MediaShellDockBinder {
    private static final String TAG = "MediaShellDockBinder";

    private static final String FEATURE_CAST_RECEIVER = "com.google.android.software.cast_receiver";
    private static final ComponentName MEDIA_SHELL_SERVICE = new ComponentName(
            "com.google.android.apps.mediashell",
            "com.google.android.apps.mediashell.MediaShellCastReceiverService");

    private static final long REBIND_DELAY_MS = 1000;

    private static MediaShellDockBinder sInstance;

    private final Context mContext;
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private boolean mDocked;
    private int mBoundUserId = UserHandle.USER_NULL;

    private final ServiceConnection mConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            Log.d(TAG, "Connected to " + name);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            // BIND_AUTO_CREATE makes the system restart and reconnect the service.
            Log.d(TAG, "Disconnected from " + name);
        }

        @Override
        public void onBindingDied(ComponentName name) {
            Log.w(TAG, "Binding died for " + name + ", rebinding");
            unbind();
            mHandler.postDelayed(MediaShellDockBinder.this::update, REBIND_DELAY_MS);
        }

        @Override
        public void onNullBinding(ComponentName name) {
            Log.w(TAG, "Null binding for " + name);
        }
    };

    private final BroadcastReceiver mDockReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            mDocked = intent.getIntExtra(Intent.EXTRA_DOCK_STATE,
                    Intent.EXTRA_DOCK_STATE_UNDOCKED) != Intent.EXTRA_DOCK_STATE_UNDOCKED;
            Log.d(TAG, "Dock state changed, docked=" + mDocked);
            update();
        }
    };

    private final BroadcastReceiver mUserReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            update();
        }
    };

    private MediaShellDockBinder(Context context) {
        mContext = context;
    }

    public static void init(Context context) {
        if (sInstance != null) {
            return;
        }
        if (!context.getPackageManager().hasSystemFeature(FEATURE_CAST_RECEIVER)
                || !GmsUtils.isGmsAvailable(context)) {
            return;
        }
        sInstance = new MediaShellDockBinder(context.getApplicationContext());
        sInstance.start();
    }

    private void start() {
        // ACTION_DOCK_EVENT is sticky, so the current dock state is delivered right away.
        mContext.registerReceiver(mDockReceiver, new IntentFilter(Intent.ACTION_DOCK_EVENT),
                Context.RECEIVER_EXPORTED);

        IntentFilter userFilter = new IntentFilter();
        userFilter.addAction(Intent.ACTION_USER_SWITCHED);
        userFilter.addAction(Intent.ACTION_USER_UNLOCKED);
        mContext.registerReceiverForAllUsers(mUserReceiver, userFilter, null, mHandler,
                Context.RECEIVER_EXPORTED);
    }

    private void update() {
        final int userId = ActivityManager.getCurrentUser();
        if (mBoundUserId != UserHandle.USER_NULL && (!mDocked || mBoundUserId != userId)) {
            unbind();
        }
        if (mDocked && mBoundUserId == UserHandle.USER_NULL) {
            bind(userId);
        }
    }

    private void bind(int userId) {
        Intent intent = new Intent(Intent.ACTION_DOCK_EVENT).setComponent(MEDIA_SHELL_SERVICE);
        try {
            if (mContext.bindServiceAsUser(intent, mConnection, Context.BIND_AUTO_CREATE,
                    UserHandle.of(userId))) {
                mBoundUserId = userId;
                Log.d(TAG, "Bound to MediaShell for user " + userId);
                return;
            }
            // Not available yet (e.g. user still locked); retried on the next user/dock event.
            mContext.unbindService(mConnection);
            Log.w(TAG, "Unable to bind to MediaShell for user " + userId);
        } catch (SecurityException e) {
            Log.e(TAG, "Failed to bind to MediaShell", e);
        }
    }

    private void unbind() {
        if (mBoundUserId == UserHandle.USER_NULL) {
            return;
        }
        mContext.unbindService(mConnection);
        Log.d(TAG, "Unbound from MediaShell for user " + mBoundUserId);
        mBoundUserId = UserHandle.USER_NULL;
    }
}
