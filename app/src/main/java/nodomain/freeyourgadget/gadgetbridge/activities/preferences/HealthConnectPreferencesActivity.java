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

import android.content.Context;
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
import kotlin.coroutines.intrinsics.IntrinsicsKt;
import kotlinx.coroutines.BuildersKt;
import kotlinx.coroutines.CoroutineStart;
import kotlinx.coroutines.Dispatchers;
import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractPreferenceFragment;
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractSettingsActivityV2;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectPermissionManager;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncWorker;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils;
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.PermissionsResultOutcome;
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesLogicKt;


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
        private SwitchPreferenceCompat syncWorkoutsPref;
        private MultiSelectListPreference selectedDevicesPref;
        private Preference healthConnectManualSettings;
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
            healthConnectManualSettings = findPreference(GBPrefs.HEALTH_CONNECT_MANUAL_SETTINGS);
            syncWorkoutsPref = findPreference(GBPrefs.HEALTH_CONNECT_SYNC_WORKOUTS);

            requestPermissionLauncher = registerForActivityResult(
                    PermissionController.createRequestPermissionResultContract(),
                    grantedPermissions -> {
                        PermissionsResultOutcome outcome = HealthConnectPermissionManager.handlePermissionsResult(requireContext(), grantedPermissions);

                        if (outcome.getMessage() != null && getContext() != null) {
                            // Toast for permission outcomes can be useful, e.g. partial grant
                            GB.toast(getContext(), outcome.getMessage(), Toast.LENGTH_LONG, outcome.getMessageType());
                        }

                        GBApplication.getPrefs().getPreferences().edit().putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, outcome.getSuccess()).apply();
                        updateHealthConnectUIState(outcome.getSuccess());

                        if (outcome.getSuccess()) {
                            scheduleHealthConnectSyncWorker(); // Schedule worker based on new state
                            if (outcome.getStartSync() && outcome.getHealthConnectClient() != null) {
                                healthConnectUtils.healthConnectDataSync(requireContext(), outcome.getHealthConnectClient(), (summary, inProgress) -> {
                                    if (healthConnectSyncStatus != null) {
                                        healthConnectSyncStatus.setSummary(summary);
                                    }
                                    if (healthConnectManualSync != null) {
                                        healthConnectManualSync.setEnabled(!inProgress);
                                    }
                                }, null);
                            }
                        } else {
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
                healthConnectEnabledPref.setEnabled(true); // Main switch always enabled to allow user interaction
            }
            if (healthConnectManualSync != null) {
                healthConnectManualSync.setVisible(enabled);
                healthConnectManualSync.setEnabled(enabled);
            }
            if (healthConnectSyncStatus != null) {
                healthConnectSyncStatus.setVisible(enabled); // Show status only if HC is supposed to be active or an error needs showing
            }
            if (healthConnectDisableNotice != null) healthConnectDisableNotice.setVisible(enabled);

            boolean intervalSyncEnabled = enabled && (syncOnEventPref != null && !syncOnEventPref.isChecked());
            if (healthConnectSyncIntervalPref != null) {
                healthConnectSyncIntervalPref.setEnabled(intervalSyncEnabled);
                updateSyncIntervalSummary(healthConnectSyncIntervalPref);
            }
            if (syncOnEventPref != null) syncOnEventPref.setEnabled(enabled);
            if (syncWorkoutsPref != null) syncWorkoutsPref.setEnabled(enabled);
            if (selectedDevicesPref != null) selectedDevicesPref.setEnabled(enabled);
            if (healthConnectManualSettings != null) healthConnectManualSettings.setEnabled(enabled);
        }

        private void showSdkStatusMessage(int sdkStatus) {
            if (healthConnectSyncStatus != null && getContext() != null) {
                int messageResId = sdkStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED
                        ? R.string.health_connect_update_required
                        : R.string.health_connect_unsupported;
                healthConnectSyncStatus.setSummary(getContext().getString(messageResId));
                healthConnectSyncStatus.setVisible(true);
            }
        }

        private void checkInitialPermissionsAndUpdateUI() {
            Context context = getContext();
            if (context == null || healthConnectEnabledPref == null) return;

            boolean hcEnabledInPrefs = GBApplication.getPrefs().getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false);
            healthConnectEnabledPref.setChecked(hcEnabledInPrefs);

            if (!hcEnabledInPrefs) {
                updateHealthConnectUIState(false);
                if (healthConnectSyncStatus != null) {
                    healthConnectSyncStatus.setSummary(""); // Clear status if disabled by user
                    healthConnectSyncStatus.setVisible(false);
                }
                WorkManager.getInstance(context).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);
                return;
            }

            int sdkStatus = HealthConnectClient.getSdkStatus(context);
            if (sdkStatus != HealthConnectClient.SDK_AVAILABLE) {
                GBApplication.getPrefs().getPreferences().edit().putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false).apply();
                updateHealthConnectUIState(false);
                showSdkStatusMessage(sdkStatus);
                WorkManager.getInstance(context).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);
                return;
            }

            HealthConnectClient client = HealthConnectClientProvider.healthConnectInit(context);
            if (client == null) {
                GBApplication.getPrefs().getPreferences().edit().putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false).apply();
                updateHealthConnectUIState(false);
                if (healthConnectSyncStatus != null) {
                    healthConnectSyncStatus.setSummary(R.string.health_connect_unavailable_summary);
                    healthConnectSyncStatus.setVisible(true);
                }
                WorkManager.getInstance(context).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);
                return;
            }

            // Clear any SDK/Client error summary if we reached here
            if (healthConnectSyncStatus != null) healthConnectSyncStatus.setSummary("");

            BuildersKt.launch(LifecycleKt.getCoroutineScope(getLifecycle()), Dispatchers.getMain(), CoroutineStart.DEFAULT, (scope, continuation) -> {
                Object resultFromKotlin = HealthConnectPreferencesLogicKt.getGrantedHealthConnectPermissions(client, (Continuation<? super Set<String>>) continuation);

                // Propagate suspension if the Kotlin function suspended
                if (resultFromKotlin == IntrinsicsKt.getCOROUTINE_SUSPENDED()) {
                    return IntrinsicsKt.getCOROUTINE_SUSPENDED();
                }

                //Signature of Kotlin function: suspend fun getGrantedHealthConnectPermissions(client: HealthConnectClient): Set<String>?
                @SuppressWarnings("unchecked")
                Set<String> grantedPermissions = (Set<String>) resultFromKotlin; // Cast once not suspended

                try {
                    if (grantedPermissions == null) {
                        // Error occurred in the Kotlin helper, it already logged the specific exception
                        LOG.error("Error checking initial Health Connect permissions: Kotlin helper indicated an error.");
                        GBApplication.getPrefs().getPreferences().edit().putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false).apply();
                        updateHealthConnectUIState(false);
                        if (healthConnectSyncStatus != null) {
                            healthConnectSyncStatus.setSummary(R.string.health_connect_permission_check_error);
                            healthConnectSyncStatus.setVisible(true);
                        }
                        WorkManager.getInstance(requireContext()).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);
                    } else {
                        // Successfully retrieved permissions (could be an empty set)
                        boolean hasPermissions = !grantedPermissions.isEmpty();

                        if (GBApplication.getPrefs().getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false) != hasPermissions) {
                            GBApplication.getPrefs().getPreferences().edit().putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, hasPermissions).apply();
                        }

                        updateHealthConnectUIState(hasPermissions);
                        if (hasPermissions) {
                            scheduleHealthConnectSyncWorker();
                        } else {
                            WorkManager.getInstance(requireContext()).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);
                        }
                    }
                } catch (Exception e) {
                    // Catch any other unexpected exceptions from the logic above (e.g., UI updates, WorkManager calls)
                    LOG.error("Error processing Health Connect permissions result or updating UI", e);
                    GBApplication.getPrefs().getPreferences().edit().putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false).apply();
                    updateHealthConnectUIState(false);
                    if (healthConnectSyncStatus != null) {
                        healthConnectSyncStatus.setSummary(R.string.health_connect_permission_check_error);
                        healthConnectSyncStatus.setVisible(true);
                    }
                    WorkManager.getInstance(requireContext()).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);
                }
                return Unit.INSTANCE;
            });
        }

        private void setupHealthConnectSwitch() {
            if (healthConnectEnabledPref == null || getContext() == null) {
                return;
            }

            healthConnectEnabledPref.setOnPreferenceChangeListener((preference, newValue) -> {
                boolean enabling = (boolean) newValue;
                Context context = getContext();
                if (context == null) return false;

                if (enabling) {
                    int sdkStatus = HealthConnectClient.getSdkStatus(context);
                    if (sdkStatus != HealthConnectClient.SDK_AVAILABLE) {
                        showSdkStatusMessage(sdkStatus);
                        return false; // Prevent switch from changing state if SDK not available
                    }
                    if (healthConnectSyncStatus != null) healthConnectSyncStatus.setSummary(""); // Clear previous SDK status msg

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
                    if (healthConnectUtils != null) {
                        requestPermissionLauncher.launch(HealthConnectPermissionManager.getRequiredHealthConnectPermissions());
                    }
                    return false; // Defer preference state change until permission result
                } else {
                    // User is disabling Health Connect
                    pendingHealthConnectPermissionRequest = false;
                    GBApplication.getPrefs().getPreferences().edit().putBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false).apply();
                    updateHealthConnectUIState(false);
                    WorkManager.getInstance(context).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);
                    if (healthConnectSyncStatus != null) healthConnectSyncStatus.setSummary(""); // Clear status
                    return true; // Allow preference state to change
                }
            });
        }

        private void setupIntervalAndEventSyncPreferences() {
            if (healthConnectSyncIntervalPref != null) {
                healthConnectSyncIntervalPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    String newIntervalStr = (String) newValue;
                    if (TextUtils.isEmpty(newIntervalStr)) {
                        // User might clear the text, treat as 0 for summary, worker schedule will handle 0.
                        updateSyncIntervalSummary((EditTextPreference) preference, 0);
                        scheduleHealthConnectSyncWorker();
                        return true; // Allow change, effectively disabling timed sync if value is not positive
                    }
                    int interval = 0;
                    try {
                        interval = Integer.parseInt(newIntervalStr);
                    } catch (NumberFormatException e) {
                        // Ignore, handled below by setting summary to invalid
                    }
                    if (interval > 0 && interval < MIN_SYNC_INTERVAL_MINUTES) {
                        interval = 0; // Treat as 0 (disabled) if below minimum
                    }
                    updateSyncIntervalSummary((EditTextPreference) preference, interval);
                    scheduleHealthConnectSyncWorker();
                    return true;
                });
                updateSyncIntervalSummary(healthConnectSyncIntervalPref); // Initial summary
            }

            if (syncOnEventPref != null && healthConnectEnabledPref != null) {
                syncOnEventPref.setOnPreferenceChangeListener((preference, newValue) -> {
                    boolean syncOnEvent = (boolean) newValue;
                    healthConnectSyncIntervalPref.setEnabled(!syncOnEvent && healthConnectEnabledPref.isChecked());
                    updateSyncIntervalSummary(healthConnectSyncIntervalPref);
                    scheduleHealthConnectSyncWorker();
                    return true;
                });
            }
        }

        private void setupManualSettingsLink() {
            if (healthConnectManualSettings != null && getContext() != null) {
                healthConnectManualSettings.setOnPreferenceClickListener(preference -> {
                    Context context = getContext();
                    if (context == null) return false;
                    try {
                        Intent healthConnectManageDataIntent = HealthConnectClient.getHealthConnectManageDataIntent(context);
                        startActivity(healthConnectManageDataIntent);
                        if (healthConnectSyncStatus != null) healthConnectSyncStatus.setSummary(""); // Clear error if successful
                    } catch (Exception e) {
                        LOG.error("Could not open Health Connect settings", e);
                        if (healthConnectSyncStatus != null) {
                            healthConnectSyncStatus.setSummary(R.string.health_connect_settings_open_error);
                            healthConnectSyncStatus.setVisible(true);
                        }
                    }
                    return true;
                });
            }
        }

        private void setupManualSyncButton() {
            if (healthConnectManualSync != null && getContext() != null) {
                if (healthConnectSyncStatus != null) {
                    healthConnectSyncStatus.setSummary(GBApplication.getPrefs().getPreferences().getString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, ""));
                }
                healthConnectManualSync.setOnPreferenceClickListener(preference -> {
                    Context context = getContext();
                    if (context == null) return false;

                    HealthConnectClient client = HealthConnectClientProvider.healthConnectInit(context);
                    if (client == null) {
                        LOG.warn("Health Connect Client could not be initialized for manual sync.");
                        if (healthConnectSyncStatus != null) {
                            healthConnectSyncStatus.setSummary(R.string.health_connect_unavailable_summary);
                            healthConnectSyncStatus.setVisible(true);
                        }
                        return false;
                    }
                    healthConnectUtils.healthConnectDataSync(context, client, (summary, inProgress) -> {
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
            if (selectedDevicesPref != null && getContext() != null) {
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
                    Context context = getContext();
                    if (context == null) {
                        return false; // Cannot proceed, so don't save.
                    }

                    if (pendingHealthConnectPermissionRequest) {
                        pendingHealthConnectPermissionRequest = false; // Consume the flag

                        // Device selection has been made (newValue), now proceed with permission request.
                        // The SDK status check here is a safeguard.
                        int sdkStatus = HealthConnectClient.getSdkStatus(context);
                        if (sdkStatus != HealthConnectClient.SDK_AVAILABLE) {
                            showSdkStatusMessage(sdkStatus);
                        } else {
                            if (healthConnectSyncStatus != null) {
                                healthConnectSyncStatus.setSummary(""); // Clear previous SDK status msg
                            }
                            // Ensure there's actually a selection if we're proceeding to permissions.
                            Set<String> newSelectedValues = (newValue instanceof Set) ? (Set<String>) newValue : null;
                            if (newSelectedValues == null || newSelectedValues.isEmpty()) {
                                LOG.warn("Device selection listener triggered but no devices selected; not launching permissions.");
                            } else {
                                if (healthConnectUtils != null) { // healthConnectUtils should be available
                                    requestPermissionLauncher.launch(HealthConnectPermissionManager.getRequiredHealthConnectPermissions());
                                } else {
                                     LOG.error("healthConnectUtils is null, cannot launch permissions.");
                                }
                            }
                        }
                    }
                    // Crucially, return true to allow the preference framework to save the new selection (newValue).
                    return true;
                });
            }
        }

        private void updateSyncIntervalSummary(EditTextPreference preference) {
            if (preference == null || getContext() == null) return;

            try {
                String textValue = preference.getText();
                if (TextUtils.isEmpty(textValue)) {
                    preference.setSummary(getString(R.string.health_connect_invalid_interval));
                    return;
                }
                int minutes = Integer.parseInt(textValue);
                preference.setSummary(getString(R.string.pref_health_connect_sync_interval_summary) + " " + minutes + " " + getString(R.string.health_connect_minutes_short));
            } catch (NumberFormatException e) {
                preference.setSummary(getString(R.string.health_connect_invalid_interval) + " '" + preference.getText() + "'");
            }
        }
        // Overload for direct setting
        private void updateSyncIntervalSummary(EditTextPreference preference, int minutes) {
            if (preference == null || getContext() == null) return;
             // This version is called when a numeric interval is known (e.g. after parsing or setting minimum)
            if (syncOnEventPref != null && syncOnEventPref.isChecked() && healthConnectEnabledPref != null && healthConnectEnabledPref.isChecked()) {
                preference.setSummary(getString(R.string.pref_health_connect_sync_on_event_summary_short));
            } else {
                if (minutes <= 0) {
                     preference.setSummary(getString(R.string.pref_health_connect_sync_on_event_summary_short));
                } else {
                     // Assuming the original intent for positive minutes was something like this:
                     preference.setSummary(getString(R.string.pref_health_connect_sync_interval_summary) + " " + minutes + " " + getString(R.string.health_connect_minutes_short));
                }
            }
        }

        private void scheduleHealthConnectSyncWorker() {
            Context context = getContext();
            if (context == null) return;

            WorkManager.getInstance(context).cancelAllWorkByTag(HEALTH_CONNECT_SYNC_WORKER_TAG);

            if (!GBApplication.getPrefs().getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false)) {
                LOG.info("Health Connect is disabled in prefs, sync worker not scheduled.");
                return;
            }

            if (syncOnEventPref != null && syncOnEventPref.isChecked()) {
                LOG.info("Sync on event is enabled, periodic (timed) sync worker not scheduled.");
                return;
            }

            int intervalToSchedule = 0;
            if (healthConnectSyncIntervalPref != null) {
                String intervalText = healthConnectSyncIntervalPref.getText();
                if (!TextUtils.isEmpty(intervalText)) {
                    try {
                        int parsedInterval = Integer.parseInt(intervalText);
                        if (parsedInterval > 0) {
                            if (parsedInterval < MIN_SYNC_INTERVAL_MINUTES) {
                                intervalToSchedule = MIN_SYNC_INTERVAL_MINUTES;
                                LOG.info("Specified interval {} min is below minimum {}, using {} min.", parsedInterval, MIN_SYNC_INTERVAL_MINUTES, intervalToSchedule);
                            } else {
                                intervalToSchedule = parsedInterval;
                            }
                        } else {
                            LOG.info("Specified interval {} is <= 0. Timed sync disabled.", parsedInterval);
                        }
                    } catch (NumberFormatException e) {
                        LOG.warn("Error parsing sync interval '{}'. Timed sync disabled.", intervalText, e);
                    }
                } else {
                    LOG.info("Sync interval is empty. Timed sync disabled.");
                }
            } else {
                LOG.warn("HealthConnectSyncIntervalPref is null. Timed sync disabled.");
            }

            if (intervalToSchedule > 0) {
                PeriodicWorkRequest syncRequest =
                        new PeriodicWorkRequest.Builder(HealthConnectSyncWorker.class, intervalToSchedule, TimeUnit.MINUTES)
                                .addTag(HEALTH_CONNECT_SYNC_WORKER_TAG)
                                .build();
                WorkManager.getInstance(context).enqueue(syncRequest);
                LOG.info("Scheduled HealthConnectSyncWorker for every {} minutes", intervalToSchedule);
            } else {
                LOG.info("HealthConnectSyncWorker not scheduled as effective interval is <= 0 or sync on event is primary.");
            }
        }
    }
}
