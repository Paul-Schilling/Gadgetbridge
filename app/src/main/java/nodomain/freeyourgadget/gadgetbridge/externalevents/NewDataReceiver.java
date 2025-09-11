/*  Copyright (C) 2025 Gideon Zenz

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.externalevents;

import static nodomain.freeyourgadget.gadgetbridge.GBApplication.ACTION_NEW_DATA;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

import androidx.core.content.ContextCompat;
import androidx.health.connect.client.HealthConnectClient;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider;

public class NewDataReceiver {
    private final Logger LOG = LoggerFactory.getLogger(NewDataReceiver.class);
    private Context context;
    private boolean registered = false;
    private NewDataReceiver.NewDataBroadcastReceiver newDataBroadcastReceiver;

    public NewDataReceiver() {
    }

    public void registerReceiver(Context context) {
        this.context = context;
        this.newDataBroadcastReceiver = new NewDataBroadcastReceiver();
        IntentFilter intentFilter = new IntentFilter(ACTION_NEW_DATA);
        ContextCompat.registerReceiver(this.context, this.newDataBroadcastReceiver, intentFilter, ContextCompat.RECEIVER_EXPORTED);
        this.registered = true;
    }

    public void unregisterReceiver() {
        if (this.registered) {
            try {
                this.context.unregisterReceiver(this.newDataBroadcastReceiver);
                this.registered = false;
            } catch (Exception e) {
                LOG.error("Error unregister volume receiver", e);
            }
        }
    }

    private static class NewDataBroadcastReceiver extends BroadcastReceiver {
        public void onReceive(Context context, Intent intent) {
            GBPrefs prefs = GBApplication.getPrefs();
            if (ACTION_NEW_DATA.equals(intent.getAction()) && prefs.getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false) &&
                    prefs.getBoolean(GBPrefs.HEALTH_CONNECT_SYNC_ON_EVENT, false)) {
                HealthConnectClient healthConnectClient = HealthConnectClientProvider.INSTANCE.healthConnectInit(context);
                if (healthConnectClient != null) {
                    new HealthConnectUtils().healthConnectDataSync(context, healthConnectClient, null, null);
                }
            }
        }
    }

}
