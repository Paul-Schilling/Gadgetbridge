/*  Copyright (C) 2025 LLan, Gideon Zenz

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of a GNU Affero General Public License as published
    by the a Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContract;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.health.connect.client.HealthConnectClient;
import androidx.health.connect.client.PermissionController;
import androidx.health.connect.client.permission.HealthPermission;
import androidx.health.connect.client.records.BodyTemperatureRecord;
import androidx.health.connect.client.records.DistanceRecord;
import androidx.health.connect.client.records.ExerciseSessionRecord;
import androidx.health.connect.client.records.HeartRateRecord;
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord;
import androidx.health.connect.client.records.OxygenSaturationRecord;
import androidx.health.connect.client.records.Record;
import androidx.health.connect.client.records.SleepSessionRecord;
import androidx.health.connect.client.records.StepsRecord;
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord;
import androidx.health.connect.client.records.Vo2MaxRecord;
import androidx.health.connect.client.records.WeightRecord;
import androidx.health.connect.client.records.metadata.DataOrigin;
import androidx.health.connect.client.records.metadata.Device;
import androidx.health.connect.client.records.metadata.Metadata;
import androidx.health.connect.client.request.ReadRecordsRequest;
import androidx.health.connect.client.response.ReadRecordsResponse;
import androidx.health.connect.client.time.TimeRangeFilter;
import androidx.health.connect.client.units.Length;
import androidx.health.connect.client.units.Mass;
import androidx.health.connect.client.units.Percentage;
import androidx.health.connect.client.units.Temperature;
import androidx.health.connect.client.units.Volume;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.ListIterator;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CountDownLatch;
import java.util.function.BiConsumer;

import kotlin.Result;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlin.jvm.JvmClassMappingKt;
import kotlin.reflect.KClass;
import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.charts.SleepAnalysis;
import nodomain.freeyourgadget.gadgetbridge.activities.charts.StepAnalysis;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager;
import nodomain.freeyourgadget.gadgetbridge.devices.SampleProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncState;
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncStateDao;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySession;
import nodomain.freeyourgadget.gadgetbridge.model.HrvSummarySample;
import nodomain.freeyourgadget.gadgetbridge.model.HrvValueSample;
import nodomain.freeyourgadget.gadgetbridge.model.Spo2Sample;
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample;
import nodomain.freeyourgadget.gadgetbridge.model.Vo2MaxSample;
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;
import nodomain.freeyourgadget.gadgetbridge.util.Prefs;

public class HealthConnectUtils {
    private static final Logger LOG = LoggerFactory.getLogger(HealthConnectUtils.class);
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss");
    @Nullable
    private final PreferenceFragmentCompat preferenceFragmentCompat;
    public final ActivityResultLauncher<Set<String>> activityResultLauncher;
    private final KClass<StepsRecord> stepsRecordKClass = JvmClassMappingKt.getKotlinClass(StepsRecord.class);
    private final KClass<HeartRateRecord> heartrateRecordKClass = JvmClassMappingKt.getKotlinClass(HeartRateRecord.class);
    private final KClass<ExerciseSessionRecord> exerciseSessionRecordKClass = JvmClassMappingKt.getKotlinClass(ExerciseSessionRecord.class);
    private final KClass<SleepSessionRecord> sleepSessionRecordKClass = JvmClassMappingKt.getKotlinClass(SleepSessionRecord.class);
    private final KClass<TotalCaloriesBurnedRecord> totalCaloriesBurnedRecordKClass = JvmClassMappingKt.getKotlinClass(TotalCaloriesBurnedRecord.class);
    private final KClass<DistanceRecord> distanceRecordKClass = JvmClassMappingKt.getKotlinClass(DistanceRecord.class);
    private final KClass<Vo2MaxRecord> vo2MaxRecordKClass = JvmClassMappingKt.getKotlinClass(Vo2MaxRecord.class);
    private final KClass<HeartRateVariabilityRmssdRecord> hrvRecordKClass = JvmClassMappingKt.getKotlinClass(HeartRateVariabilityRmssdRecord.class);
    private final KClass<WeightRecord> weightRecordKClass = JvmClassMappingKt.getKotlinClass(WeightRecord.class);
    private final KClass<OxygenSaturationRecord> spo2RecordKClass = JvmClassMappingKt.getKotlinClass(OxygenSaturationRecord.class);

    private final KClass<BodyTemperatureRecord> bodyTemperatureRecordKClass = JvmClassMappingKt.getKotlinClass(BodyTemperatureRecord.class);
    public final Set<String> requiredHealthConnectPermissions = Set.of(
            HealthPermission.getReadPermission(stepsRecordKClass),
            HealthPermission.getWritePermission(stepsRecordKClass),
            HealthPermission.getReadPermission(heartrateRecordKClass),
            HealthPermission.getWritePermission(heartrateRecordKClass),
            HealthPermission.getReadPermission(exerciseSessionRecordKClass),
            HealthPermission.getWritePermission(exerciseSessionRecordKClass),
            HealthPermission.getReadPermission(sleepSessionRecordKClass),
            HealthPermission.getWritePermission(sleepSessionRecordKClass),
            HealthPermission.getReadPermission(totalCaloriesBurnedRecordKClass),
            HealthPermission.getWritePermission(totalCaloriesBurnedRecordKClass),
            HealthPermission.getReadPermission(distanceRecordKClass),
            HealthPermission.getWritePermission(distanceRecordKClass),
            HealthPermission.getReadPermission(vo2MaxRecordKClass),
            HealthPermission.getWritePermission(vo2MaxRecordKClass),
            HealthPermission.getReadPermission(hrvRecordKClass),
            HealthPermission.getWritePermission(hrvRecordKClass),
            HealthPermission.getReadPermission(weightRecordKClass),
            HealthPermission.getWritePermission(weightRecordKClass),
            HealthPermission.getReadPermission(spo2RecordKClass),
            HealthPermission.getWritePermission(spo2RecordKClass),
            HealthPermission.getReadPermission(bodyTemperatureRecordKClass),
            HealthPermission.getWritePermission(bodyTemperatureRecordKClass)
    );

    public HealthConnectUtils(@Nullable PreferenceFragmentCompat fragmentCompat) {
        preferenceFragmentCompat = fragmentCompat;
        if (fragmentCompat != null) {
            ActivityResultContract<Set<String>, Set<String>> requestPermissionResultContract = PermissionController.createRequestPermissionResultContract();
            activityResultLauncher = preferenceFragmentCompat.registerForActivityResult(
                    requestPermissionResultContract,
                    this::permissionCallback
            );
        } else {
            activityResultLauncher = null;
        }
    }

    @SuppressLint("RestrictedApi")
    private void permissionCallback(Set<String> granted) {
        if (preferenceFragmentCompat == null) return;
        Context context = preferenceFragmentCompat.getContext();
        Preference pref = preferenceFragmentCompat.findPreference(GBPrefs.HEALTH_CONNECT_ENABLED);
        if(pref == null) {
            LOG.error("Health Connect Preference is null, cannot proceed with permission callback");
            return;
        }
        if(granted.isEmpty()) {
            // All permissions denied
            pref.performClick();
            GB.toast(context, "All Health Connect Permissions denied", Toast.LENGTH_LONG, GB.ERROR);
        } else {
            pref.setEnabled(false);
            Preference healthConnectManualSync = preferenceFragmentCompat.findPreference(GBPrefs.HEALTH_CONNECT_MANUAL_SYNC);
            Preference healthConnectSyncStatus = preferenceFragmentCompat.findPreference(GBPrefs.HEALTH_CONNECT_SYNC_STATUS);

            LOG.info("Resetting Health Connect sync history upon (re-)enabling the connection.");
            DBHandler db = null;
            try {
                db = GBApplication.acquireDB();
                db.getDaoSession().getHealthConnectSyncStateDao().deleteAll();
                GB.toast(context, "Health Connect sync history has been reset.", Toast.LENGTH_SHORT, GB.INFO);
                LOG.info("Health Connect sync history reset successfully.");
            } catch (Exception e) {
                LOG.error("Failed to reset Health Connect sync history.", e);
                GB.toast(context, "Failed to reset Health Connect sync history.", Toast.LENGTH_LONG, GB.ERROR);
            } finally {
                if (db != null) {
                    try {
                        GBApplication.releaseDB();
                    } catch (Exception e) {
                        LOG.error("Error releasing DB after resetting sync state", e);
                    }
                }
            }


            HealthConnectClient healthConnectClient = healthConnectInit(context);
            if (healthConnectClient != null) {
                assert context != null;
                healthConnectDataSync(context, healthConnectClient, (summary, inProgress) -> {
                    if (healthConnectSyncStatus != null) {
                        healthConnectSyncStatus.setSummary(summary);
                    }
                    if (healthConnectManualSync != null) {
                        healthConnectManualSync.setEnabled(!inProgress);
                    }
                });
            }

            if (healthConnectManualSync != null) {
                healthConnectManualSync.setVisible(true);
            }
            if (healthConnectSyncStatus != null) {
                healthConnectSyncStatus.setVisible(true);
            }
            Preference disableNotice = preferenceFragmentCompat.findPreference(GBPrefs.HEALTH_CONNECT_DISABLE_NOTICE);
            if (disableNotice != null) {
                disableNotice.setVisible(true);
            }
        }
    }

    public static HealthConnectClient healthConnectInit(Context context) {
        int availabilityStatus = HealthConnectClient.getSdkStatus(context);
        if (availabilityStatus == HealthConnectClient.SDK_UNAVAILABLE) {
            GB.toast(context, "Health Connect not supported on this Android Version", Toast.LENGTH_LONG, GB.ERROR);
            GB.toast(context, R.string.health_connect_unsupported, Toast.LENGTH_LONG, GB.ERROR);
            return null;
        }
        if (availabilityStatus == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED) {
            GB.toast(context, R.string.health_connect_update_required, Toast.LENGTH_LONG, GB.ERROR);
            return null;
        }
        return HealthConnectClient.getOrCreate(context);
    }

    private String addTimestamp(String message) {
        return TIME_FORMATTER.format(ZonedDateTime.now()) + ": " + message;
    }

    private void updateSyncStatus(String message, boolean inProgress, @Nullable BiConsumer<String, Boolean> summaryCallback, @NonNull Handler mainHandler) {
        final String summary = addTimestamp(message);
        GBApplication.getPrefs().getPreferences().edit().putString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, summary).apply();

        if (summaryCallback != null) {
            mainHandler.post(() -> summaryCallback.accept(summary, inProgress));
        }
    }

    private final Object healthConnectDataSyncMonitor = new Object();
    public void healthConnectDataSync(final @NonNull Context context, final @NonNull HealthConnectClient healthConnectClient, @Nullable BiConsumer<String, Boolean> summaryCallback) {
        Handler mainHandler = new Handler(Looper.getMainLooper());
        updateSyncStatus("Syncing...", true, summaryCallback, mainHandler);

        new Thread(() -> {
            try {
                synchronized (healthConnectDataSyncMonitor) {
                    healthConnectDataSyncImp(context, healthConnectClient, summaryCallback, mainHandler);
                }
                updateSyncStatus("Finished Health Connect Data Sync for all selected devices.", false, summaryCallback, mainHandler);
            } catch (final Throwable e) {
                LOG.error("Error during healthConnectDataSyncImp for Health Connect", e);
                updateSyncStatus("Health Connect Data Sync: " + e.getLocalizedMessage(), false, summaryCallback, mainHandler);
            }
        }).start();
    }

    private void healthConnectDataSyncImp(final @NonNull Context context, final @NonNull HealthConnectClient healthConnectClient,
                                          @Nullable BiConsumer<String, Boolean> summaryCallback, @NonNull Handler mainHandler) {
        ZoneOffset offset = ZonedDateTime.now(TimeZone.getDefault().toZoneId()).getOffset();
        Prefs prefs = GBApplication.getPrefs();
        Set<String> selectedDevices = prefs.getStringSet("health_connect_devices_multiselect", new java.util.HashSet<>(20));

        if (selectedDevices == null || selectedDevices.isEmpty()) {
            throw new RuntimeException("No devices selected");
        }
        DeviceManager manager = GBApplication.app().getDeviceManager();

        long syncIntervalInSeconds = 24 * 60 * 60; // 24 hour chunks
        long lookBackInSeconds = 24 * 60 * 60; // 24 hours look-back for context

        for (final String targetAddress : selectedDevices) {
            GBDevice gbDevice = manager.getDeviceByAddress(targetAddress);
            if (gbDevice == null) {
                throw new RuntimeException("Device for address " + targetAddress + " not found");
            }

            DeviceCoordinator deviceCoordinator = gbDevice.getDeviceCoordinator();
            if (!deviceCoordinator.supportsActivityTracking(gbDevice)) {
                LOG.warn("Device {} doesn't provide activity data", gbDevice.getAliasOrName());
                continue;
            }

            final Metadata metadata = new Metadata(
                    Metadata.RECORDING_METHOD_UNKNOWN,
                    "",
                    new DataOrigin(context.getPackageName()),
                    Instant.now(),
                    "",
                    0L,
                    new Device(Device.TYPE_UNKNOWN, gbDevice.getType().name(), gbDevice.getModel())
            );

            Instant overallStartTs;
            Instant overallEndTs;
            DBHandler db = null;
            try {
                db = GBApplication.acquireDB();
                nodomain.freeyourgadget.gadgetbridge.entities.Device device = DBHelper.getDevice(gbDevice, db.getDaoSession());
                HealthConnectSyncStateDao syncStateDao = db.getDaoSession().getHealthConnectSyncStateDao();
                HealthConnectSyncState syncState = syncStateDao.load(device.getId());
                if (syncState != null) {
                    overallStartTs = Instant.ofEpochSecond(syncState.getLastSyncTimestamp());
                } else {
                    overallStartTs = getFirstSampleTimestamp(deviceCoordinator, gbDevice, db);
                    if (overallStartTs == null) {
                        LOG.info("No Health Connect Data found for Device {}", gbDevice.getName());
                        continue;
                    }
                }
                overallEndTs = getLastSampleTimestamp(deviceCoordinator, gbDevice, db);
                if (overallEndTs == null) {
                    LOG.info("No Health Connect Data found for Device {}", gbDevice.getName());
                    continue;
                }
            } catch (Exception e) {
                LOG.error("Error during initial DBAccess for Health Connect (getFirstSampleTimestamp) for device {}", gbDevice.getName(), e);
                throw new RuntimeException(e);
            } finally {
                if (db != null) {
                    GBApplication.releaseDB();
                }
            }

            if (overallEndTs.isBefore(overallStartTs) || overallEndTs.equals(overallStartTs)) {
                LOG.info("No new data to sync for device {}", gbDevice.getName());
                continue;
            }
            LOG.info("Overall sync range for {}: {} to {}", gbDevice.getName(), overallStartTs, overallEndTs);
            Instant currentSliceStartTs = overallStartTs;

            while (currentSliceStartTs.isBefore(overallEndTs)) {
                Instant currentSliceEndTs = currentSliceStartTs.plusSeconds(syncIntervalInSeconds);
                if (currentSliceEndTs.isAfter(overallEndTs)) {
                    currentSliceEndTs = overallEndTs;
                }

                if (!currentSliceEndTs.isAfter(currentSliceStartTs)) {
                    break;
                }

                LOG.info("Processing slice for {}: {} to {}", gbDevice.getName(), currentSliceStartTs, currentSliceEndTs);

                final String summary = "Syncing " + gbDevice.getAliasOrName() + ": " +
                        DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(ZonedDateTime.ofInstant(currentSliceStartTs, offset)) +
                        " to " +
                        DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(ZonedDateTime.ofInstant(currentSliceEndTs, offset));
                updateSyncStatus(summary, true, summaryCallback, mainHandler);

                DBHandler sliceDb = null;
                try {
                    sliceDb = GBApplication.acquireDB();
                    Instant queryStartTs = currentSliceStartTs.minusSeconds(lookBackInSeconds);
                    LOG.info("Querying Gadgetbridge DB for {} from {} to {}", gbDevice.getName(), queryStartTs, currentSliceEndTs);

                    logHealthConnectData(healthConnectClient, queryStartTs, currentSliceEndTs);
                    if (deviceCoordinator.supportsActivityTracking(gbDevice)) {
                        List<? extends ActivitySample> overlappedSamples = getActivitySamples(sliceDb, gbDevice, (int) queryStartTs.getEpochSecond(), (int) currentSliceEndTs.getEpochSecond());
                        if (overlappedSamples.isEmpty()) {
                            LOG.info("Found no overlapped samples in Gadgetbridge DB");
                        } else {
                            LOG.info("Found {} overlapped samples in Gadgetbridge DB. First: {}, Last: {}",
                                    overlappedSamples.size(),
                                    overlappedSamples.get(0),
                                    overlappedSamples.get(overlappedSamples.size() - 1));

                            if (!overlappedSamples.isEmpty()) {
                                syncStepsAndHeartRate(offset, overlappedSamples, healthConnectClient, metadata, currentSliceStartTs);
                            }

                            syncWorkouts(context, offset, overlappedSamples, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs);
                            syncSleep(offset, overlappedSamples, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs);
                        }
                    }
                    if (deviceCoordinator.supportsVO2Max(gbDevice)) {
                        syncVo2Max(offset, sliceDb, gbDevice, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs);
                    }
                    if (deviceCoordinator.supportsHrvMeasurement(gbDevice)) {
                        syncHrv(offset, sliceDb, gbDevice, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs);
                    }
                    if (deviceCoordinator.supportsWeightMeasurement(gbDevice)) {
                        syncWeight(offset, sliceDb, gbDevice, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs);
                    }
                    if (deviceCoordinator.supportsSpo2(gbDevice)) {
                        syncSpo2(offset, sliceDb, gbDevice, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs);
                    }
                    if (deviceCoordinator.supportsTemperatureMeasurement(gbDevice)) {
                        syncTemperature(offset, sliceDb, gbDevice, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs);
                    }

                } catch (Exception e) {
                    LOG.error("Error during DBAccess or sync for Health Connect slice ({} to {}) for device {}", currentSliceStartTs, currentSliceEndTs, gbDevice.getName(), e);
                } finally {
                    if (sliceDb != null) {
                        GBApplication.releaseDB();
                    }
                }
                currentSliceStartTs = currentSliceEndTs;
            }

            try {
                db = GBApplication.acquireDB();
                nodomain.freeyourgadget.gadgetbridge.entities.Device device = DBHelper.getDevice(gbDevice, db.getDaoSession());
                HealthConnectSyncStateDao syncStateDao = db.getDaoSession().getHealthConnectSyncStateDao();
                HealthConnectSyncState syncState = new HealthConnectSyncState(device.getId(), overallEndTs.getEpochSecond(), overallEndTs.getEpochSecond());
                LOG.info("Updating sync state for {} to {}", gbDevice.getName(), overallEndTs);
                syncStateDao.insertOrReplace(syncState);
            } catch (Exception e) {
                LOG.error("Error updating Health Connect sync state for device {}", gbDevice.getName(), e);
            } finally {
                if (db != null) {
                    GBApplication.releaseDB();
                }
            }
        }
    }

    private static List<? extends ActivitySample> getActivitySamples(DBHandler db, GBDevice device, int tsFrom, int tsTo) {
        SampleProvider<? extends ActivitySample> provider = device.getDeviceCoordinator().getSampleProvider(device, db.getDaoSession());
        return provider.getAllActivitySamples(tsFrom, tsTo);
    }
    private static Instant getFirstSampleTimestamp(DeviceCoordinator deviceCoordinator, GBDevice device, DBHandler db) {
        SampleProvider<? extends ActivitySample> provider = deviceCoordinator.getSampleProvider(device, db.getDaoSession());
        ActivitySample firstSample = provider.getFirstActivitySample();
        if (firstSample == null) {
            return null;
        }
        return Instant.ofEpochSecond(firstSample.getTimestamp());
    }
    private static Instant getLastSampleTimestamp(DeviceCoordinator deviceCoordinator, GBDevice device, DBHandler db) {
        SampleProvider<? extends ActivitySample> provider = deviceCoordinator.getSampleProvider(device, db.getDaoSession());
        ActivitySample lastSample = provider.getLatestActivitySample();
        if (lastSample == null) {
            return null;
        }
        return Instant.ofEpochSecond(lastSample.getTimestamp());
    }

    private final static int CHUNK_SIZE = 200;

    private static void insertRecordsWithLatch(List<Record> records, HealthConnectClient healthConnectClient, String logContext) {
        if (records.isEmpty()) {
            return;
        }
        CountDownLatch latch = new CountDownLatch(1);
        healthConnectClient.insertRecords(records, new Continuation<>() {
            @NotNull
            @Override
            public CoroutineContext getContext() {
                return EmptyCoroutineContext.INSTANCE;
            }

            @Override
            public void resumeWith(@NotNull Object o) {
                latch.countDown();
            }
        });
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void syncStepsAndHeartRate(ZoneOffset offset, List<? extends ActivitySample> deviceSamples,
                                              HealthConnectClient healthConnectClient, Metadata metadata, Instant sliceStart) {

        final List<ActivitySample> cleanedStepSamples = new ArrayList<>(deviceSamples.size());
        for (final ActivitySample sample : deviceSamples) {
            if (sample.getSteps() > 0) {
                cleanedStepSamples.add(sample);
            }
        }
        LOG.info("Processing {} samples for steps", cleanedStepSamples.size());
        if (!cleanedStepSamples.isEmpty()) {
            LOG.debug("First step sample: {}", cleanedStepSamples.get(0));
            LOG.debug("Last step sample: {}", cleanedStepSamples.get(cleanedStepSamples.size() - 1));
        }

        final List<Record> stepsRecordList = new ArrayList<>(cleanedStepSamples.size());
        final ListIterator<ActivitySample> stepIterator = cleanedStepSamples.listIterator();
        ActivitySample lastSample = null;
        if (stepIterator.hasNext()) {
            lastSample = stepIterator.next();
        }
        while (stepIterator.hasNext()) {
            ActivitySample sample = stepIterator.next();
            if (lastSample != null) {
                Instant startTs = Instant.ofEpochSecond(lastSample.getTimestamp());
                Instant endTs = Instant.ofEpochSecond(sample.getTimestamp());
                long stepDelta = sample.getSteps() - lastSample.getSteps();
                if (endTs.isAfter(startTs) && stepDelta > 0 && endTs.isAfter(sliceStart)) {
                    stepsRecordList.add(new StepsRecord(startTs, offset, endTs, offset, stepDelta, metadata));
                }
            }
            lastSample = sample;
        }
        cleanedStepSamples.clear();

        final int stepsLength = stepsRecordList.size();
        for (int start = 0; start < stepsLength; start += CHUNK_SIZE) {
            final int end = Math.min(start + CHUNK_SIZE, stepsLength);
            insertRecordsWithLatch(stepsRecordList.subList(start, end), healthConnectClient, "steps");
        }

        final List<ActivitySample> cleanedHeartrateSamples = new ArrayList<>(deviceSamples.size());
        for (final ActivitySample sample : deviceSamples) {
            if (sample.getHeartRate() > 0 && sample.getHeartRate() < 255) {
                cleanedHeartrateSamples.add(sample);
            }
        }
        LOG.info("Processing {} samples for heart rate", cleanedHeartrateSamples.size());
        if (!cleanedHeartrateSamples.isEmpty()) {
            LOG.debug("First heart rate sample: {}", cleanedHeartrateSamples.get(0));
            LOG.debug("Last heart rate sample: {}", cleanedHeartrateSamples.get(cleanedHeartrateSamples.size() - 1));
        }


        if (cleanedHeartrateSamples.isEmpty()) {
            return;
        }

        final List<Record> heartRateRecordList = new ArrayList<>();
        List<HeartRateRecord.Sample> currentSamples = new ArrayList<>();
        ActivitySample previousSample = null;

        for (final ActivitySample currentSample : cleanedHeartrateSamples) {
            if (previousSample != null) {
                Instant prevTimestamp = Instant.ofEpochSecond(previousSample.getTimestamp());
                Instant currentTimestamp = Instant.ofEpochSecond(currentSample.getTimestamp());

                boolean newDay = !ZonedDateTime.ofInstant(prevTimestamp, offset).toLocalDate().equals(ZonedDateTime.ofInstant(currentTimestamp, offset).toLocalDate());
                boolean gapTooLong = currentTimestamp.getEpochSecond() - prevTimestamp.getEpochSecond() > 15 * 60;

                if (newDay || gapTooLong || currentSamples.size() >= 1000) {
                    if (!currentSamples.isEmpty()) {
                        Instant recordStartTime = currentSamples.get(0).getTime();
                        Instant recordEndTime = currentSamples.get(currentSamples.size() - 1).getTime();
                        if (recordEndTime.isAfter(recordStartTime) && recordEndTime.isAfter(sliceStart)) {
                            heartRateRecordList.add(new HeartRateRecord(recordStartTime, offset, recordEndTime, offset, new ArrayList<>(currentSamples), metadata));
                        }
                    }
                    currentSamples.clear();
                }
            }
            currentSamples.add(new HeartRateRecord.Sample(Instant.ofEpochSecond(currentSample.getTimestamp()), currentSample.getHeartRate()));
            previousSample = currentSample;
        }

        // Add the last batch of samples
        if (!currentSamples.isEmpty()) {
            Instant recordStartTime = currentSamples.get(0).getTime();
            Instant recordEndTime = currentSamples.get(currentSamples.size() - 1).getTime();
            if (recordEndTime.isAfter(recordStartTime) && recordEndTime.isAfter(sliceStart)) {
                heartRateRecordList.add(new HeartRateRecord(recordStartTime, offset, recordEndTime, offset, currentSamples, metadata));
            }
        }


        final int heartLength = heartRateRecordList.size();
        for (int start = 0; start < heartLength; start += CHUNK_SIZE) {
            final int end = Math.min(start + CHUNK_SIZE, heartLength);
            insertRecordsWithLatch(heartRateRecordList.subList(start, end), healthConnectClient, "heart rate");
        }
    }

    private void syncWorkouts(Context context, ZoneOffset offset, List<? extends ActivitySample> deviceSamples, HealthConnectClient healthConnectClient, Metadata metadata, Instant sliceStart, Instant sliceEnd) {
        StepAnalysis stepAnalysis = new StepAnalysis();
        List<ActivitySession> workouts = stepAnalysis.calculateStepSessions(deviceSamples);
        LOG.info("Found {} potential workouts", workouts.size());

        for (ActivitySession workout : workouts) {
            Instant workoutStart = workout.getStartTime().toInstant();
            Instant workoutEnd = workout.getEndTime().toInstant();
            // Sync sessions that overlap with the current slice
            if (workoutStart.isBefore(sliceEnd) && workoutEnd.isAfter(sliceStart)) {
                LOG.info("Syncing workout: {}", workout);
                Instant start = workout.getStartTime().toInstant();
                Instant end = workout.getEndTime().toInstant();

                List<Record> records = new ArrayList<>();
                records.add(new ExerciseSessionRecord(
                        start, offset,
                        end, offset,
                        metadata,
                        mapActivityKindToExerciseType(workout.getActivityKind()),
                        workout.getActivityKind().getLabel(context)
                ));

                if (workout.getDistance() > 0) {
                    records.add(new DistanceRecord(start, offset, end, offset,
                            Length.meters(workout.getDistance()), metadata));
                }
                insertRecordsWithLatch(records, healthConnectClient, "workout");
            } else {
                LOG.debug("Skipping workout outside of slice: {}", workout);
            }
        }
    }

    private int mapActivityKindToExerciseType(ActivityKind activityKind) {
        return switch (activityKind) {
            case RUNNING -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING;
            case WALKING -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING;
            case SWIMMING -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL;
            case CYCLING -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING;
            default -> ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT;
        };
    }

    private void syncSleep(ZoneOffset offset, List<? extends ActivitySample> deviceSamples,
                           HealthConnectClient healthConnectClient, Metadata metadata, Instant sliceStart, Instant sliceEnd) {
        if (deviceSamples.isEmpty()) {
            return;
        }

        List<List<ActivitySample>> sleepSessions = new ArrayList<>();
        List<ActivitySample> currentSession = new ArrayList<>();

        // Group samples into sessions
        ActivitySample lastSample = null;
        for (ActivitySample sample : deviceSamples) {
            if (isSleep(sample)) {
                if (lastSample != null) {
                    long timeDiff = sample.getTimestamp() - lastSample.getTimestamp();
                    if (timeDiff > SleepAnalysis.MAX_WAKE_PHASE_LENGTH) {
                        if (currentSession.stream().mapToLong(ActivitySample::getTimestamp).max().orElse(0) -
                                currentSession.stream().mapToLong(ActivitySample::getTimestamp).min().orElse(0)
                                > SleepAnalysis.MIN_SESSION_LENGTH) {
                            sleepSessions.add(new ArrayList<>(currentSession));
                        }
                        currentSession.clear();
                    }
                }
                currentSession.add(sample);
            } else {
                if (currentSession.stream().mapToLong(ActivitySample::getTimestamp).max().orElse(0) -
                        currentSession.stream().mapToLong(ActivitySample::getTimestamp).min().orElse(0)
                        > SleepAnalysis.MIN_SESSION_LENGTH) {
                    sleepSessions.add(new ArrayList<>(currentSession));
                }
                currentSession.clear();
            }
            lastSample = sample;
        }
        if (currentSession.stream().mapToLong(ActivitySample::getTimestamp).max().orElse(0) -
                currentSession.stream().mapToLong(ActivitySample::getTimestamp).min().orElse(0)
                > SleepAnalysis.MIN_SESSION_LENGTH) {
            sleepSessions.add(currentSession);
        }

        LOG.info("Found {} potential sleep sessions", sleepSessions.size());

        for (List<ActivitySample> sessionSamples : sleepSessions) {
            if (sessionSamples.isEmpty() || sessionSamples.size() < 2) continue;

            Instant sessionStart = Instant.ofEpochSecond(sessionSamples.get(0).getTimestamp());
            Instant sessionEnd = Instant.ofEpochSecond(sessionSamples.get(sessionSamples.size() - 1).getTimestamp());

            if (sessionStart.isBefore(sliceEnd) && sessionEnd.isAfter(sliceStart)) {

                LOG.info("Syncing sleep session from {} to {}", sessionStart, sessionEnd);

                List<SleepSessionRecord.Stage> stages = new ArrayList<>();
                if (sessionSamples.size() > 1) {
                    for (int i = 0; i < sessionSamples.size() - 1; ) {
                        int stageType = mapActivityKindToSleepStage(sessionSamples.get(i).getKind());
                        int j = i + 1;
                        while(j < sessionSamples.size() -1 && mapActivityKindToSleepStage(sessionSamples.get(j).getKind()) == stageType) {
                            j++;
                        }
                        Instant stageStartInstant = Instant.ofEpochSecond(sessionSamples.get(i).getTimestamp());
                        Instant stageEndInstant = Instant.ofEpochSecond(sessionSamples.get(j).getTimestamp());
                        if (stageType != SleepSessionRecord.STAGE_TYPE_UNKNOWN && stageEndInstant.isAfter(stageStartInstant)) {
                            stages.add(new SleepSessionRecord.Stage(stageStartInstant, stageEndInstant, stageType));
                        }
                        i = j;
                    }
                }

                if (stages.isEmpty()) {
                    LOG.warn("No sleep stages found for session");
                    continue;
                }

                // Adjust the start and end times to match the stages
                Instant recordStart = stages.get(0).getStartTime();
                Instant recordEnd = stages.get(stages.size() - 1).getEndTime();

                try {
                    SleepSessionRecord sessionRecord = new SleepSessionRecord(
                            recordStart, offset,
                            recordEnd, offset,
                            metadata,
                            "Sleep Session",
                            null, // notes
                            stages
                    );
                    insertRecordsWithLatch(List.of(sessionRecord), healthConnectClient, "sleep session");
                } catch (IllegalArgumentException e) {
                    LOG.error("Could not create SleepSessionRecord for session", e);
                }
            } else {
                LOG.debug("Skipping sleep session outside of slice");
            }
        }
    }

    private boolean isSleep(ActivitySample sample) {
        return sample.getKind() == ActivityKind.DEEP_SLEEP ||
                sample.getKind() == ActivityKind.LIGHT_SLEEP ||
                sample.getKind() == ActivityKind.REM_SLEEP ||
                sample.getKind() == ActivityKind.AWAKE_SLEEP;
    }

    private int mapActivityKindToSleepStage(ActivityKind activityKind) {
        if (activityKind == ActivityKind.DEEP_SLEEP) {
            return SleepSessionRecord.STAGE_TYPE_DEEP;
        } else if (activityKind == ActivityKind.LIGHT_SLEEP) {
            return SleepSessionRecord.STAGE_TYPE_LIGHT;
        } else if (activityKind == ActivityKind.REM_SLEEP) {
            return SleepSessionRecord.STAGE_TYPE_REM;
        } else if (activityKind == ActivityKind.AWAKE_SLEEP) {
            return SleepSessionRecord.STAGE_TYPE_AWAKE;
        }
        return SleepSessionRecord.STAGE_TYPE_UNKNOWN;
    }

    private void syncVo2Max(ZoneOffset offset, DBHandler db, GBDevice gbDevice, HealthConnectClient healthConnectClient, Metadata metadata, Instant sliceStart, Instant sliceEnd) {
        TimeSampleProvider<? extends Vo2MaxSample> provider = gbDevice.getDeviceCoordinator().getVo2MaxSampleProvider(gbDevice, db.getDaoSession());
        if (provider == null) return;
        List<? extends Vo2MaxSample> samples = provider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli());
        LOG.info("Found {} vo2max samples", samples.size());
        List<Record> records = new ArrayList<>();
        for (Vo2MaxSample sample : samples) {
            Instant timestamp = Instant.ofEpochMilli(sample.getTimestamp());
            records.add(new Vo2MaxRecord(
                    timestamp,
                    offset,
                    metadata,
                    Volume.milliliters(sample.getValue()).getMilliliters(),
                    Vo2MaxRecord.MEASUREMENT_METHOD_METABOLIC_CART
            ));
        }
        insertRecordsWithLatch(records, healthConnectClient, "vo2max");
    }

    private void syncHrv(ZoneOffset offset, DBHandler db, GBDevice gbDevice, HealthConnectClient healthConnectClient, Metadata metadata, Instant sliceStart, Instant sliceEnd) {
        DeviceCoordinator coordinator = gbDevice.getDeviceCoordinator();
        TimeSampleProvider<? extends HrvSummarySample> summaryProvider = coordinator.getHrvSummarySampleProvider(gbDevice, db.getDaoSession());

        List<Record> records = new ArrayList<>();

        if (summaryProvider != null) {
            List<? extends HrvSummarySample> summarySamples = summaryProvider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli());
            if (!summarySamples.isEmpty()) {
                LOG.info("Found {} hrv summary samples", summarySamples.size());
                for (HrvSummarySample sample : summarySamples) {
                    if (sample.getLastNightAverage() > 0) {
                        Instant timestamp = Instant.ofEpochMilli(sample.getTimestamp());
                        records.add(new HeartRateVariabilityRmssdRecord(
                                timestamp,
                                offset,
                                sample.getLastNightAverage(),
                                metadata
                        ));
                    }
                }
            }
        }

        if (records.isEmpty()) {
            TimeSampleProvider<? extends HrvValueSample> valueProvider = coordinator.getHrvValueSampleProvider(gbDevice, db.getDaoSession());
            if (valueProvider != null) {
                List<? extends HrvValueSample> valueSamples = valueProvider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli());
                if (!valueSamples.isEmpty()) {
                    LOG.info("Found {} hrv value samples", valueSamples.size());
                    double averageHrv = valueSamples.stream()
                            .mapToInt(HrvValueSample::getValue)
                            .average()
                            .orElse(0.0);

                    if (averageHrv > 0) {
                        Instant firstSampleTime = Instant.ofEpochMilli(valueSamples.get(0).getTimestamp());
                        records.add(new HeartRateVariabilityRmssdRecord(
                                firstSampleTime,
                                offset,
                                averageHrv,
                                metadata
                        ));
                    }
                }
            }
        }

        insertRecordsWithLatch(records, healthConnectClient, "hrv");
    }

    private void syncWeight(ZoneOffset offset, DBHandler db, GBDevice gbDevice, HealthConnectClient healthConnectClient, Metadata metadata, Instant sliceStart, Instant sliceEnd) {
        TimeSampleProvider<? extends WeightSample> provider = gbDevice.getDeviceCoordinator().getWeightSampleProvider(gbDevice, db.getDaoSession());
        if (provider == null) return;
        List<? extends WeightSample> samples = provider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli());
        LOG.info("Found {} weight samples", samples.size());
        List<Record> records = new ArrayList<>();
        for (WeightSample sample : samples) {
            Instant timestamp = Instant.ofEpochMilli(sample.getTimestamp());
            records.add(new WeightRecord(
                    timestamp,
                    offset,
                    Mass.kilograms(sample.getWeightKg()),
                    metadata
            ));
        }
        insertRecordsWithLatch(records, healthConnectClient, "weight");
    }
    private void syncSpo2(ZoneOffset offset, DBHandler db, GBDevice gbDevice, HealthConnectClient healthConnectClient, Metadata metadata, Instant sliceStart, Instant sliceEnd) {
        TimeSampleProvider<? extends Spo2Sample> provider = gbDevice.getDeviceCoordinator().getSpo2SampleProvider(gbDevice, db.getDaoSession());
        if (provider == null) return;
        List<? extends Spo2Sample> samples = provider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli());
        LOG.info("Found {} spo2 samples", samples.size());
        List<Record> records = new ArrayList<>();
        for (Spo2Sample sample : samples) {
            Instant timestamp = Instant.ofEpochMilli(sample.getTimestamp());
            records.add(new OxygenSaturationRecord(
                    timestamp,
                    offset,
                    new Percentage(sample.getSpo2()),
                    metadata
            ));
        }
        insertRecordsWithLatch(records, healthConnectClient, "spo2");
    }

    private void syncTemperature(ZoneOffset offset, DBHandler db, GBDevice gbDevice, HealthConnectClient healthConnectClient, Metadata metadata, Instant sliceStart, Instant sliceEnd) {
        TimeSampleProvider<? extends TemperatureSample> provider = gbDevice.getDeviceCoordinator().getTemperatureSampleProvider(gbDevice, db.getDaoSession());
        if (provider == null) return;
        List<? extends TemperatureSample> samples = provider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli());
        LOG.info("Found {} temperature samples", samples.size());

        if (samples.isEmpty()) {
            return;
        }

        List<Record> records = new ArrayList<>();

        for (int i = 0; i < samples.size(); ) {
            TemperatureSample startSample = samples.get(i);
            int j = i + 1;
            while (j < samples.size() && samples.get(j).getTemperature() == startSample.getTemperature()) {
                j++;
            }
            // Now we have a group from i to j-1
            Instant timestamp = Instant.ofEpochMilli(startSample.getTimestamp());
            int measurementLocation = Integer.parseInt(GBApplication.getPrefs().getString(GBPrefs.HEALTH_CONNECT_BODY_TEMPERATURE_MEASUREMENT_LOCATION, "3"));
            records.add(new BodyTemperatureRecord(
                    timestamp,
                    offset,
                    metadata,
                    Temperature.celsius(startSample.getTemperature()),
                    measurementLocation
            ));
            i = j; // Move to the next group
        }

        insertRecordsWithLatch(records, healthConnectClient, "temperature");
    }

    private void logHealthConnectData(HealthConnectClient healthConnectClient, Instant start, Instant end) {
        LOG.info("--- Logging existing Health Connect data from {} to {} ---", start, end);
        logRecords(healthConnectClient, new ReadRecordsRequest<>(stepsRecordKClass, TimeRangeFilter.between(start, end), Collections.emptySet(), false, 1000, null), "Steps");
        logRecords(healthConnectClient, new ReadRecordsRequest<>(heartrateRecordKClass, TimeRangeFilter.between(start, end), Collections.emptySet(), false, 1000, null), "HeartRate");
        logRecords(healthConnectClient, new ReadRecordsRequest<>(exerciseSessionRecordKClass, TimeRangeFilter.between(start, end), Collections.emptySet(), false, 1000, null), "ExerciseSession");
        logRecords(healthConnectClient, new ReadRecordsRequest<>(sleepSessionRecordKClass, TimeRangeFilter.between(start, end), Collections.emptySet(), false, 1000, null), "SleepSession");
        logRecords(healthConnectClient, new ReadRecordsRequest<>(vo2MaxRecordKClass, TimeRangeFilter.between(start, end), Collections.emptySet(), false, 1000, null), "Vo2Max");
        logRecords(healthConnectClient, new ReadRecordsRequest<>(hrvRecordKClass, TimeRangeFilter.between(start, end), Collections.emptySet(), false, 1000, null), "HRV");
        logRecords(healthConnectClient, new ReadRecordsRequest<>(weightRecordKClass, TimeRangeFilter.between(start, end), Collections.emptySet(), false, 1000, null), "Weight");
        logRecords(healthConnectClient, new ReadRecordsRequest<>(spo2RecordKClass, TimeRangeFilter.between(start, end), Collections.emptySet(), false, 1000, null), "SpO2");
        logRecords(healthConnectClient, new ReadRecordsRequest<>(bodyTemperatureRecordKClass, TimeRangeFilter.between(start, end), Collections.emptySet(), false, 1000, null), "Temperature");
        LOG.info("--- Finished logging existing HealthConnect data ---");
    }

    private <T extends Record> void logRecords(HealthConnectClient healthConnectClient, ReadRecordsRequest<T> request, String recordType) {
        CountDownLatch latch = new CountDownLatch(1);
        healthConnectClient.readRecords(request, new Continuation<>() {
            @NotNull
            @Override
            public CoroutineContext getContext() {
                return EmptyCoroutineContext.INSTANCE;
            }

            @SuppressWarnings("unchecked")
            @Override
            public void resumeWith(@NotNull Object o) {
                if (o instanceof Result.Failure) {
                    LOG.error("Error reading {} records from Health Connect", recordType, ((Result.Failure) o).exception);
                } else {
                    ReadRecordsResponse<T> response = (ReadRecordsResponse<T>) o;
                    List<T> records = response.getRecords();
                    LOG.info("Found {} {} records in Health Connect:", records.size(), recordType);
                    if (!records.isEmpty()) {
                        LOG.debug("First record: {}", records.get(0));
                        LOG.debug("Last record: {}", records.get(records.size() - 1));
                    }
                }
                latch.countDown();
            }
        });
        try {
            latch.await();
        } catch (InterruptedException e) {
            LOG.error("Interrupted while waiting for Health Connect record read", e);
            Thread.currentThread().interrupt();
        }
    }
}
