/*  Copyright (C) 2025 LLan, Gideon Zenz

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
    along with this program.  If not, see <https://www.gnu.org/licenses/>.
*/
package nodomain.freeyourgadget.gadgetbridge.activities.preferences;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.TextUtils;

import androidx.health.connect.client.HealthConnectClient;
import androidx.lifecycle.LifecycleKt;
import androidx.preference.EditTextPreference;
import androidx.preference.MultiSelectListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.SwitchPreferenceCompat;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlinx.coroutines.BuildersKt;
import kotlinx.coroutines.CoroutineStart;
import kotlinx.coroutines.Dispatchers;
import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment;
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractSettingsActivityV2;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncWorker;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils;

public class HealthConnectPreferencesActivity extends AbstractSettingsActivityV2 {
    protected String fragmentTag() {
        return HealthConnectPreferencesFragment.FRAGMENT_TAG;
    }

    @Override
    protected PreferenceFragmentCompat newFragment() {
        return new HealthConnectPreferencesFragment();
    }

    public static class HealthConnectPreferencesFragment extends AbstractPreferenceFragment {
        protected static final Logger LOG = LoggerFactory.getLogger(HealthConnectPreferencesFragment.class);

        static final String FRAGMENT_TAG = "HEALTH_CONNECT_PREFERENCES_FRAGMENT";
        private static final String HEALTH_CONNECT_SYNC_WORKER_TAG = "HealthConnectSyncWorker";
        private static final int MIN_SYNC_INTERVAL_MINUTES = 15;


        private final HealthConnectUtils healthConnectUtils = new HealthConnectUtils(this);

        @Override
        public void onCreatePreferences(final Bundle savedInstanceState, final String rootKey) {
            setPreferencesFromResource(R.xml.health_connect_preferences, rootKey);

            setupHealthConnectSwitch();

            final EditTextPreference healthConnectSyncIntervalPref = findPreference(GBPrefs.HEALTH_CONNECT_SYNC_INTERVAL);
            if (healthConnectSyncIntervalPref != null) {
                healthConnectSyncIntervalPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    String newIntervalStr = (String) newValue;
                    if (TextUtils.isEmpty(newIntervalStr)) {
                        return false;
                    }
                    try {
                        int interval = Integer.parseInt(newIntervalStr);
                        if (interval > 0 && interval < MIN_SYNC_INTERVAL_MINUTES) {
                            interval = MIN_SYNC_INTERVAL_MINUTES;
                            healthConnectSyncIntervalPref.setText(String.valueOf(interval));
                        }
                        updateSyncIntervalSummary(healthConnectSyncIntervalPref, interval);
                        scheduleHealthConnectSyncWorker();
                    } catch (NumberFormatException e) {
                        return false;
                    }
                    return true;
                });
                // Set initial summary
                try {
                    int currentInterval = Integer.parseInt(healthConnectSyncIntervalPref.getText());
                    updateSyncIntervalSummary(healthConnectSyncIntervalPref, currentInterval);
                } catch (NumberFormatException e) {
                    // ignore
                }
            }

            final SwitchPreferenceCompat syncOnEventPref = findPreference(GBPrefs.HEALTH_CONNECT_SYNC_ON_EVENT);
            if (syncOnEventPref != null && healthConnectSyncIntervalPref != null) {
                syncOnEventPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    boolean syncOnEvent = (boolean) newValue;
                    healthConnectSyncIntervalPref.setEnabled(!syncOnEvent);
                    if (syncOnEvent) {
                        healthConnectSyncIntervalPref.setText("0");
                        updateSyncIntervalSummary(healthConnectSyncIntervalPref, 0);
                    }
                    scheduleHealthConnectSyncWorker();
                    return true;
                });
                // Initial state
                healthConnectSyncIntervalPref.setEnabled(!syncOnEventPref.isChecked());
            }

            final Preference healthConnectManualSettings = findPreference(GBPrefs.HEALTH_CONNECT_MANUAL_SETTINGS);
            if (healthConnectManualSettings != null) {
                healthConnectManualSettings.setOnPreferenceClickListener(preference -> {
                    Intent healthConnectManageDataIntent = HealthConnectClient.getHealthConnectManageDataIntent(requireContext());
                    startActivity(healthConnectManageDataIntent);
                    return true;
                });
            }



            final Preference healthConnectManualSync = findPreference(GBPrefs.HEALTH_CONNECT_MANUAL_SYNC);
            if (healthConnectManualSync != null) {
                final Preference healthConnectSyncStatus = findPreference(GBPrefs.HEALTH_CONNECT_SYNC_STATUS);
                if (healthConnectSyncStatus != null) {
                    healthConnectSyncStatus.setSummary(GBApplication.getPrefs().getPreferences().getString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, ""));
                }
                healthConnectManualSync.setOnPreferenceClickListener(preference -> {
                    HealthConnectClient healthConnectClient = HealthConnectUtils.healthConnectInit(getContext());
                    if (healthConnectClient == null) {
                        LOG.warn("Health Connect Client could not be initialized for manual sync.");
                        return false;
                    }
                    healthConnectUtils.healthConnectDataSync(getContext(), healthConnectClient, (summary, inProgress) -> {
                        if (healthConnectSyncStatus != null) {
                            healthConnectSyncStatus.setSummary(summary);
                            GBApplication.getPrefs().getPreferences().edit().putString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, summary).apply();
                        }
                        healthConnectManualSync.setEnabled(!inProgress);
                    }, null);
                    return true;
                });
            }

            final MultiSelectListPreference selectedDevicesPref = findPreference("health_connect_devices_multiselect");
            if (selectedDevicesPref != null) {
                List<GBDevice> devices = GBApplication.app().getDeviceManager().getDevices();
                List<String> deviceMACs = new ArrayList<>();
                List<String> deviceNames = new ArrayList<>();
                for (GBDevice dev : devices) {
                    DeviceCoordinator deviceCoordinator = dev.getDeviceCoordinator();
                    if(!deviceCoordinator.supportsActivityTracking(dev)) {
                        continue;
                    }
                    deviceMACs.add(dev.getAddress());
                    deviceNames.add(dev.getAliasOrName());
                }
                selectedDevicesPref.setEntryValues(deviceMACs.toArray(new String[0]));
                selectedDevicesPref.setEntries(deviceNames.toArray(new String[0]));
            }
        }

        private void setupHealthConnectSwitch() {
            final Preference healthConnectEnabledPref = findPreference(GBPrefs.HEALTH_CONNECT_ENABLED);
            if (healthConnectEnabledPref == null) {
                return;
            }

            HealthConnectClient healthConnectClient = HealthConnectUtils.healthConnectInit(getContext());
            if (healthConnectClient == null) {
                healthConnectEnabledPref.setEnabled(false);
                LOG.warn("Health Connect Client could not be initialized, disabling Health Connect preferences");
                return;
            }

            BuildersKt.launch(LifecycleKt.getCoroutineScope(getLifecycle()), Dispatchers.getMain(), CoroutineStart.DEFAULT, (scope, continuation) -> {
                try {
                    @SuppressWarnings("unchecked")
                    Set<String> grantedPermissions = (Set<String>) healthConnectClient.getPermissionController().getGrantedPermissions((Continuation<? super Set<String>>) continuation);

                    if (grantedPermissions == null) {
                        LOG.warn("Health Connect Client returned null for granted permissions, disabling Health Connect preferences");
                        healthConnectEnabledPref.setEnabled(false);
                        return Unit.INSTANCE;
                    }

                    healthConnectEnabledPref.setOnPreferenceChangeListener((preference, exportHealthConnectEnabled) -> {
                        if ((boolean) exportHealthConnectEnabled) {
                            if (!grantedPermissions.containsAll(healthConnectUtils.getRequiredHealthConnectPermissions())) {
                                healthConnectUtils.getActivityResultLauncher().launch(healthConnectUtils.getRequiredHealthConnectPermissions());
                            }
                            scheduleHealthConnectSyncWorker();
                        } else {
                            WorkManager.getInstance(requireContext()).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);
                        }
                        return true;
                    });

                    if (grantedPermissions.containsAll(healthConnectUtils.getRequiredHealthConnectPermissions())) {
                        healthConnectEnabledPref.setEnabled(false);
                    } else {
                        healthConnectEnabledPref.setEnabled(true);
                        SharedPreferences.Editor editor = GBApplication.getPrefs().getPreferences().edit();
                        editor.putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false);
                        editor.apply();
                        findPreference(GBPrefs.HEALTH_CONNECT_MANUAL_SYNC).setVisible(false);
                        findPreference(GBPrefs.HEALTH_CONNECT_SYNC_STATUS).setVisible(false);
                        findPreference(GBPrefs.HEALTH_CONNECT_DISABLE_NOTICE).setVisible(false);
                    }
                } catch (Exception e) {
                    LOG.error("Error getting Health Connect permissions", e);
                    healthConnectEnabledPref.setEnabled(false);
                }
                return Unit.INSTANCE;
            });
        }

        private void updateSyncIntervalSummary(EditTextPreference preference, int minutes) {
            preference.setSummary(getString(R.string.pref_health_connect_sync_interval_summary) + " Currently: " + minutes + " minutes");
        }

        private void scheduleHealthConnectSyncWorker() {
            WorkManager.getInstance(requireContext()).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);
            EditTextPreference healthConnectSyncIntervalPref = findPreference(GBPrefs.HEALTH_CONNECT_SYNC_INTERVAL);
            int interval = 180; // 3 hours in minutes
            if (healthConnectSyncIntervalPref != null) {
                try {
                    interval = Integer.parseInt(healthConnectSyncIntervalPref.getText());
                    if (interval > 0 && interval < MIN_SYNC_INTERVAL_MINUTES) {
                        interval = MIN_SYNC_INTERVAL_MINUTES;
                    }
                } catch (NumberFormatException e) {
                    // Use default
                }
            }

            if (interval > 0) {
                PeriodicWorkRequest syncRequest =
                        new PeriodicWorkRequest.Builder(HealthConnectSyncWorker.class, interval, TimeUnit.MINUTES)
                                .addTag(HEALTH_CONNECT_SYNC_WORKER_TAG)
                                .build();
                WorkManager.getInstance(requireContext()).enqueue(syncRequest);
            }
        }
    }
}
