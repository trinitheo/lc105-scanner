package com.trinitheo.lc105;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Auto-connect's alarm (look for the adapter again), and getting going again after the phone
 * restarts or the app is updated, if auto-connect is on.
 */
public final class TruckReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        TruckSession s = TruckSession.get(c);
        String a = intent == null ? null : intent.getAction();
        if (TruckSession.ACTION_TICK.equals(a)) {
            s.kick();
            return;
        }
        if (s.isAuto()) {
            TruckService.sync(c);
            s.kick();
        }
    }
}
