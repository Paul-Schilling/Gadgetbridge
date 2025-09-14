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
import androidx.fragment.app.DialogFragment;
import androidx.health.connect.client.HealthConnectClient;
import androidx.health.connect.client.PermissionController;
import androidx.lifecycle.LifecycleKt;
import androidx.preference.EditTextPreference;
import androidx.preference.MultiSelectListPreference;
import androidx.preference.MultiSelectListPreferenceDialogFragmentCompat;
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
        private static final String HC_DEVICE_SELECT_DIALOG_TAG = "HC_DEVICE_SELECT_DIALOG";

        private HealthConnectUtils healthConnectUtils;
        private ActivityResultLauncher<Set<String>> requestPermissionLauncher;

        private SwitchPreferenceCompat healthConnectEnabledPref;
        private Preference healthConnectManualSync;
        private Preference healthConnectSyncStatus;
        private Preference healthConnectDisableNotice;
        private EditTextPreference healthConnectSyncIntervalPref;
        private SwitchPreferenceCompat syncOnEventPref;
        private MultiSelectListPreference selectedDevicesPref;
        private boolean pendingHealthConnectPermissionRequest = false;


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
            selectedDevicesPref = findPreference(GBPrefs.HEALTH_CONNECT_DEVICE_SELECTION);

            requestPermissionLauncher = registerForActivityResult(
                    PermissionController.createRequestPermissionResultContract(),
                    grantedPermissions -> {
                        PermissionsResultOutcome outcome = HealthConnectPermissionManager.handlePermissionsResult(requireContext(), grantedPermissions);

                        if (outcome.getMessage() != null && getContext() != null) {
                            GB.toast(getContext(), outcome.getMessage(), Toast.LENGTH_LONG, outcome.getMessageType());
                        }

                        updateHealthConnectUIState(outcome.getSuccess());
                        GBApplication.getPrefs().getPreferences().edit().putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, outcome.getSuccess()).apply();

                        if (outcome.getStartSync() && outcome.getHealthConnectClient() != null) {
                            healthConnectUtils.healthConnectDataSync(requireContext(), outcome.getHealthConnectClient(), (summary, inProgress) -> {
                                if (healthConnectSyncStatus != null) {
                                    healthConnectSyncStatus.setSummary(summary);
                                }
                                if (healthConnectManualSync != null) {
                                    healthConnectManualSync.setEnabled(!inProgress);
                                }
                            }, null);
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

            checkInitialPermissionsAndUpdateUI();
        }

        private void updateHealthConnectUIState(boolean enabled) {
            if (healthConnectEnabledPref != null) {
                healthConnectEnabledPref.setChecked(enabled);
                healthConnectEnabledPref.setEnabled(true);
            }
            if (healthConnectManualSync != null) healthConnectManualSync.setVisible(enabled);
            if (healthConnectSyncStatus != null) healthConnectSyncStatus.setVisible(enabled);
            if (healthConnectDisableNotice != null) healthConnectDisableNotice.setVisible(enabled);
            if (healthConnectSyncIntervalPref != null) healthConnectSyncIntervalPref.setEnabled(enabled && (syncOnEventPref != null && !syncOnEventPref.isChecked()));
            if (syncOnEventPref != null) syncOnEventPref.setEnabled(enabled);
        }

        private void checkInitialPermissionsAndUpdateUI() {
            if (healthConnectEnabledPref == null) return;

            HealthConnectClient client = HealthConnectClientProvider.healthConnectInit(getContext());
            if (client == null) {
                healthConnectEnabledPref.setEnabled(false);
                healthConnectEnabledPref.setSummary(R.string.health_connect_unavailable_summary);
                updateHealthConnectUIState(false);
                return;
            }
            healthConnectEnabledPref.setSummary("");

            BuildersKt.launch(LifecycleKt.getCoroutineScope(getLifecycle()), Dispatchers.getMain(), CoroutineStart.DEFAULT, (scope, continuation) -> {
                try {
                    @SuppressWarnings("unchecked")
                    Set<String> grantedPermissions = (Set<String>) client.getPermissionController().getGrantedPermissions((Continuation<? super Set<String>>) continuation);
                    boolean hasPermissions = grantedPermissions != null && !grantedPermissions.isEmpty();
                    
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
                        healthConnectEnabledPref.setEnabled(false);
                        healthConnectEnabledPref.setSummary(R.string.health_connect_permission_check_error);
                    }
                    updateHealthConnectUIState(false);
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
                    if (selectedDevicesPref != null && selectedDevicesPref.getKey() != null) {
                        Set<String> currentValues = selectedDevicesPref.getValues();
                        if (currentValues == null || currentValues.isEmpty()) {
                            pendingHealthConnectPermissionRequest = true;
                            if (getParentFragmentManager().findFragmentByTag(HC_DEVICE_SELECT_DIALOG_TAG) == null) {
                                DialogFragment dialog = MultiSelectListPreferenceDialogFragmentCompat.newInstance(selectedDevicesPref.getKey());
                                dialog.setTargetFragment(HealthConnectPreferencesFragment.this, 0);
                                dialog.show(getParentFragmentManager(), HC_DEVICE_SELECT_DIALOG_TAG);
                            }
                            return false; // Wait for dialog result before proceeding
                        }
                    }
                    // Devices already selected, or no dialog needed.
                    if (healthConnectUtils != null) {
                        requestPermissionLauncher.launch(HealthConnectPermissionManager.getRequiredHealthConnectPermissions());
                    }
                    return false; // Defer preference state change until permission result
                } else {
                    // User is disabling Health Connect
                    pendingHealthConnectPermissionRequest = false;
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
                        healthConnectSyncIntervalPref.setText("0");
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
                    HealthConnectClient client = HealthConnectClientProvider.healthConnectInit(getContext());
                    if (client == null) {
                        LOG.warn("Health Connect Client could not be initialized for manual sync.");
                        if (getContext() != null) GB.toast(getContext(), getContext().getString(R.string.health_connect_unavailable_summary), Toast.LENGTH_LONG, GB.ERROR);
                        return false;
                    }
                    healthConnectUtils.healthConnectDataSync(getContext(), client, (summary, inProgress) -> {
                        if (healthConnectSyncStatus != null) {
                            healthConnectSyncStatus.setSummary(summary);
                        }
                        GBApplication.getPrefs().getPreferences().edit().putString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, summary).apply();
                        healthConnectManualSync.setEnabled(!inProgress);
                    }, null);
                    return true;
                });
            }
        }

        private void setupDeviceMultiSelectList() {
            if (selectedDevicesPref != null) {
                List<GBDevice> devices = GBApplication.app().getDeviceManager().getDevices();
                List<String> deviceMACs = new ArrayList<>();
                List<String> deviceNames = new ArrayList<>();
                for (GBDevice dev : devices) {
                    deviceMACs.add(dev.getAddress());
                    deviceNames.add(dev.getAliasOrName());
                }
                selectedDevicesPref.setEntryValues(deviceMACs.toArray(new String[0]));
                selectedDevicesPref.setEntries(deviceNames.toArray(new String[0]));

                selectedDevicesPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    if (pendingHealthConnectPermissionRequest) {
                        pendingHealthConnectPermissionRequest = false; // Consume the flag
                        // Regardless of device selection in the dialog, proceed to permissions.
                        if (healthConnectUtils != null) {
                            requestPermissionLauncher.launch(HealthConnectPermissionManager.getRequiredHealthConnectPermissions());
                        }
                    }
                    return true; // Allow the preference to save its new value
                });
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

            if (!GBApplication.getPrefs().getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false)) {
                return;
            }

            int interval = 180;
            boolean syncOnEvent = syncOnEventPref != null && syncOnEventPref.isChecked();

            if (!syncOnEvent && healthConnectSyncIntervalPref != null) {
                try {
                    interval = Integer.parseInt(healthConnectSyncIntervalPref.getText());
                    if (interval > 0 && interval < MIN_SYNC_INTERVAL_MINUTES) {
                        interval = MIN_SYNC_INTERVAL_MINUTES;
                    }
                } catch (NumberFormatException e) { /* Use default */ }
            } else if (syncOnEvent) {
                 LOG.info("Sync on event is enabled, periodic sync worker not scheduled based on interval.");
                return;
            }

            if (interval > 0) {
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
