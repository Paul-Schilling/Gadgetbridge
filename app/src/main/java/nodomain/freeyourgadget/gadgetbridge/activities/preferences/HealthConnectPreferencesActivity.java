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
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.activities.preferences;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.health.connect.client.HealthConnectClient;
import androidx.health.connect.client.PermissionController;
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
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectPermissionManager;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncWorker;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.PermissionsResultOutcome;

public class HealthConnectPreferencesActivity extends AbstractSettingsActivityV2 {
    @Override
    protected PreferenceFragmentCompat newFragment() {
        return new HealthConnectPreferencesFragment();
    }

    public static class HealthConnectPreferencesFragment extends AbstractPreferenceFragment {
        protected static final Logger LOG = LoggerFactory.getLogger(HealthConnectPreferencesFragment.class);

        private static final String HEALTH_CONNECT_SYNC_WORKER_TAG = "HealthConnectSyncWorker";
        private static final int MIN_SYNC_INTERVAL_MINUTES = 15;

        private HealthConnectUtils healthConnectUtils;
        private ActivityResultLauncher<Set<String>> requestPermissionLauncher;

        private SwitchPreferenceCompat healthConnectEnabledPref;
        private Preference healthConnectManualSync;
        private Preference healthConnectSyncStatus;
        private Preference healthConnectDisableNotice;
        private EditTextPreference healthConnectSyncIntervalPref;
        private SwitchPreferenceCompat syncOnEventPref;


        @Override
        public void onCreatePreferences(final Bundle savedInstanceState, final String rootKey) {
            setPreferencesFromResource(R.xml.health_connect_preferences, rootKey);

            healthConnectUtils = new HealthConnectUtils();

            healthConnectEnabledPref = findPreference(GBPrefs.HEALTH_CONNECT_ENABLED);
            healthConnectManualSync = findPreference(GBPrefs.HEALTH_CONNECT_MANUAL_SYNC);
            healthConnectSyncStatus = findPreference(GBPrefs.HEALTH_CONNECT_SYNC_STATUS);
            healthConnectDisableNotice = findPreference(GBPrefs.HEALTH_CONNECT_DISABLE_NOTICE);
            healthConnectSyncIntervalPref = findPreference(GBPrefs.HEALTH_CONNECT_SYNC_INTERVAL);
            syncOnEventPref = findPreference(GBPrefs.HEALTH_CONNECT_SYNC_ON_EVENT);

            requestPermissionLauncher = registerForActivityResult(
                    PermissionController.createRequestPermissionResultContract(),
                    grantedPermissions -> {
                        PermissionsResultOutcome outcome = HealthConnectPermissionManager.INSTANCE.handlePermissionsResult(requireContext(), grantedPermissions);

                        if (outcome.getMessage() != null && getContext() != null) {
                            GB.toast(getContext(), outcome.getMessage(), Toast.LENGTH_LONG, outcome.getMessageType());
                        }

                        updateHealthConnectUIState(outcome.getSuccess());
                        // Persist the choice
                        GBApplication.getPrefs().getPreferences().edit().putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, outcome.getSuccess()).apply();


                        if (outcome.getStartSync() && outcome.getHealthConnectClient() != null) {
                            healthConnectUtils.healthConnectDataSync(requireContext(), outcome.getHealthConnectClient(), (summary, inProgress) -> {
                                if (healthConnectSyncStatus != null) {
                                    healthConnectSyncStatus.setSummary(summary);
                                }
                                if (healthConnectManualSync != null) {
                                    healthConnectManualSync.setEnabled(!inProgress);
                                }
                            }, null, false); // false for forceFullResync initially
                            scheduleHealthConnectSyncWorker();
                        } else if (!outcome.getSuccess()) {
                            WorkManager.getInstance(requireContext()).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);
                        }
                    });

            setupHealthConnectSwitch();
            setupIntervalAndEventSyncPreferences();
            setupManualSettingsLink();
            setupManualSyncButton();
            setupDeviceMultiSelectList();

            // Set initial UI state based on current permissions
            checkInitialPermissionsAndUpdateUI();
        }

        private void updateHealthConnectUIState(boolean enabled) {
            if (healthConnectEnabledPref != null) {
                healthConnectEnabledPref.setChecked(enabled);
                healthConnectEnabledPref.setEnabled(true); // Ensure switch is always modifiable unless HC unavailable
            }
            if (healthConnectManualSync != null) healthConnectManualSync.setVisible(enabled);
            if (healthConnectSyncStatus != null) healthConnectSyncStatus.setVisible(enabled);
            if (healthConnectDisableNotice != null) healthConnectDisableNotice.setVisible(enabled);

            // Sync interval and event sync should only be configurable if HC is enabled
            if (healthConnectSyncIntervalPref != null) healthConnectSyncIntervalPref.setEnabled(enabled && (syncOnEventPref != null && !syncOnEventPref.isChecked()));
            if (syncOnEventPref != null) syncOnEventPref.setEnabled(enabled);
        }

        private void checkInitialPermissionsAndUpdateUI() {
            if (healthConnectEnabledPref == null) return;

            HealthConnectClient client = HealthConnectClientProvider.INSTANCE.healthConnectInit(getContext());
            if (client == null) {
                healthConnectEnabledPref.setEnabled(false);
                healthConnectEnabledPref.setSummary(R.string.health_connect_unavailable_summary);
                // Make sure other HC related prefs are hidden if HC is not available at all
                updateHealthConnectUIState(false);
                return;
            }
            healthConnectEnabledPref.setSummary(""); // Clear unavailable summary if client is fine

            BuildersKt.launch(LifecycleKt.getCoroutineScope(getLifecycle()), Dispatchers.getMain(), CoroutineStart.DEFAULT, (scope, continuation) -> {
                try {
                    @SuppressWarnings("unchecked")
                    Set<String> grantedPermissions = (Set<String>) client.getPermissionController().getGrantedPermissions((Continuation<? super Set<String>>) continuation);
                    boolean hasPermissions = grantedPermissions != null && grantedPermissions.containsAll(HealthConnectPermissionManager.INSTANCE.getRequiredHealthConnectPermissions());
                    
                    // Update persisted state if it's out of sync with actual permissions
                    if (GBApplication.getPrefs().getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false) != hasPermissions) {
                         GBApplication.getPrefs().getPreferences().edit().putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, hasPermissions).apply();
                    }
                    
                    updateHealthConnectUIState(hasPermissions);
                    if (hasPermissions) {
                        scheduleHealthConnectSyncWorker();
                    } else {
                        WorkManager.getInstance(requireContext()).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);
                    }

                } catch (Exception e) {
                    LOG.error("Error checking initial Health Connect permissions", e);
                    if (healthConnectEnabledPref != null) {
                        healthConnectEnabledPref.setEnabled(false); // Disable if error
                        healthConnectEnabledPref.setSummary(R.string.health_connect_permission_check_error);
                    }
                    updateHealthConnectUIState(false); // Hide related prefs on error
                }
                return Unit.INSTANCE;
            });
        }


        private void setupHealthConnectSwitch() {
            if (healthConnectEnabledPref == null) {
                return;
            }

            healthConnectEnabledPref.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean enabling = (boolean) newValue;
                if (enabling) {
                    // Launch permission request, UI update will be handled in launcher callback
                    if (healthConnectUtils != null) {
                        requestPermissionLauncher.launch(HealthConnectPermissionManager.INSTANCE.getRequiredHealthConnectPermissions());
                    }
                    return false; // Defer preference state change until permission result
                } else {
                    // User is disabling Health Connect
                    GBApplication.getPrefs().getPreferences().edit().putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false).apply();
                    updateHealthConnectUIState(false);
                    WorkManager.getInstance(requireContext()).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);
                    return true; // Allow preference state to change
                }
            });
        }

        private void setupIntervalAndEventSyncPreferences() {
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
                try {
                    int currentInterval = Integer.parseInt(healthConnectSyncIntervalPref.getText());
                    updateSyncIntervalSummary(healthConnectSyncIntervalPref, currentInterval);
                } catch (NumberFormatException e) { /* ignore */ }
            }

            if (syncOnEventPref != null && healthConnectSyncIntervalPref != null) {
                syncOnEventPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    boolean syncOnEvent = (boolean) newValue;
                    healthConnectSyncIntervalPref.setEnabled(!syncOnEvent && healthConnectEnabledPref.isChecked());
                    if (syncOnEvent) {
                        healthConnectSyncIntervalPref.setText("0"); // Or some indicator that it's not used
                        updateSyncIntervalSummary(healthConnectSyncIntervalPref, 0);
                    }
                    scheduleHealthConnectSyncWorker();
                    return true;
                });
                healthConnectSyncIntervalPref.setEnabled(!syncOnEventPref.isChecked() && healthConnectEnabledPref.isChecked());
            }
        }

        private void setupManualSettingsLink() {
            final Preference healthConnectManualSettings = findPreference(GBPrefs.HEALTH_CONNECT_MANUAL_SETTINGS);
            if (healthConnectManualSettings != null) {
                healthConnectManualSettings.setOnPreferenceClickListener(preference -> {
                    Intent healthConnectManageDataIntent = HealthConnectClient.getHealthConnectManageDataIntent(requireContext());
                    startActivity(healthConnectManageDataIntent);
                    return true;
                });
            }
        }

        private void setupManualSyncButton() {
            if (healthConnectManualSync != null) {
                if (healthConnectSyncStatus != null) {
                    healthConnectSyncStatus.setSummary(GBApplication.getPrefs().getPreferences().getString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, ""));
                }
                healthConnectManualSync.setOnPreferenceClickListener(preference -> {
                    HealthConnectClient client = HealthConnectClientProvider.INSTANCE.healthConnectInit(getContext());
                    if (client == null) {
                        LOG.warn("Health Connect Client could not be initialized for manual sync.");
                        if (getContext() != null) GB.toast(getContext(), "Health Connect not available for manual sync.", Toast.LENGTH_LONG, GB.ERROR);
                        return false;
                    }
                    healthConnectUtils.healthConnectDataSync(getContext(), client, (summary, inProgress) -> {
                        if (healthConnectSyncStatus != null) {
                            healthConnectSyncStatus.setSummary(summary);
                        }
                        // Persist last manual sync status
                        GBApplication.getPrefs().getPreferences().edit().putString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, summary).apply();
                        healthConnectManualSync.setEnabled(!inProgress);
                    }, null, true); // true for forceFullResync for manual action
                    return true;
                });
            }
        }

        private void setupDeviceMultiSelectList() {
            final MultiSelectListPreference selectedDevicesPref = findPreference("health_connect_devices_multiselect");
            if (selectedDevicesPref != null) {
                List<GBDevice> devices = GBApplication.app().getDeviceManager().getDevices();
                List<String> deviceMACs = new ArrayList<>();
                List<String> deviceNames = new ArrayList<>();
                for (GBDevice dev : devices) {
                    DeviceCoordinator deviceCoordinator = dev.getDeviceCoordinator();
                    if (!deviceCoordinator.supportsActivityTracking(dev)) {
                        continue;
                    }
                    deviceMACs.add(dev.getAddress());
                    deviceNames.add(dev.getAliasOrName());
                }
                selectedDevicesPref.setEntryValues(deviceMACs.toArray(new String[0]));
                selectedDevicesPref.setEntries(deviceNames.toArray(new String[0]));
            }
        }

        private void updateSyncIntervalSummary(EditTextPreference preference, int minutes) {
            if (minutes == 0 && syncOnEventPref != null && syncOnEventPref.isChecked()){
                 preference.setSummary(getString(R.string.pref_health_connect_sync_on_event_summary_short));
            } else {
                 preference.setSummary(getString(R.string.pref_health_connect_sync_interval_summary) + " " + minutes + " " + getString(R.string.health_connect_minutes_short));
            }
        }

        private void scheduleHealthConnectSyncWorker() {
            WorkManager.getInstance(requireContext()).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);

            // Only schedule if Health Connect is actually enabled (permissions granted)
            if (!GBApplication.getPrefs().getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false)) {
                return;
            }

            int interval = 180; // Default: 3 hours in minutes
            boolean syncOnEvent = syncOnEventPref != null && syncOnEventPref.isChecked();

            if (!syncOnEvent && healthConnectSyncIntervalPref != null) {
                try {
                    interval = Integer.parseInt(healthConnectSyncIntervalPref.getText());
                    if (interval > 0 && interval < MIN_SYNC_INTERVAL_MINUTES) {
                        interval = MIN_SYNC_INTERVAL_MINUTES;
                    }
                } catch (NumberFormatException e) { /* Use default */ }
            } else if (syncOnEvent) {
                // If sync on event is enabled, periodic worker is not needed based on interval.
                 LOG.info("Sync on event is enabled, periodic sync worker not scheduled based on interval.");
                return;
            }


            if (interval > 0) { // Ensure interval is positive to schedule
                PeriodicWorkRequest syncRequest =
                        new PeriodicWorkRequest.Builder(HealthConnectSyncWorker.class, interval, TimeUnit.MINUTES)
                                .addTag(HEALTH_CONNECT_SYNC_WORKER_TAG)
                                .build();
                WorkManager.getInstance(requireContext()).enqueue(syncRequest);
                LOG.info("Scheduled HealthConnectSyncWorker for every {} minutes", interval);
            } else {
                LOG.info("HealthConnectSyncWorker not scheduled as interval is <= 0 or sync on event is primary.");
            }
        }
    }
}
