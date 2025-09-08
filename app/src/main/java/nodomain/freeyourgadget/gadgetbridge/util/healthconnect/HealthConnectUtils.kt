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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.edit
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.AbstractSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncStateDao
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.*
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.function.BiConsumer

class HealthConnectUtils(private val preferenceFragmentCompat: PreferenceFragmentCompat?) {
    val activityResultLauncher: ActivityResultLauncher<Set<String>>?
    val requiredHealthConnectPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(StepsRecord::class),
        HealthPermission.getWritePermission(StepsRecord::class),
        HealthPermission.getReadPermission(HeartRateRecord::class),
        HealthPermission.getWritePermission(HeartRateRecord::class),
        HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        HealthPermission.getWritePermission(ExerciseSessionRecord::class),
        HealthPermission.getReadPermission(SleepSessionRecord::class),
        HealthPermission.getWritePermission(SleepSessionRecord::class),
        HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getReadPermission(DistanceRecord::class),
        HealthPermission.getWritePermission(DistanceRecord::class),
        HealthPermission.getReadPermission(Vo2MaxRecord::class),
        HealthPermission.getWritePermission(Vo2MaxRecord::class),
        HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class),
        HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class),
        HealthPermission.getReadPermission(WeightRecord::class),
        HealthPermission.getWritePermission(WeightRecord::class),
        HealthPermission.getReadPermission(OxygenSaturationRecord::class),
        HealthPermission.getWritePermission(OxygenSaturationRecord::class),
        HealthPermission.getReadPermission(BodyTemperatureRecord::class),
        HealthPermission.getWritePermission(BodyTemperatureRecord::class),
        HealthPermission.getReadPermission(SkinTemperatureRecord::class),
        HealthPermission.getWritePermission(SkinTemperatureRecord::class)
    )

    private enum class HealthConnectDataType {
        ACTIVITY,
        SLEEP,
        VO2MAX,
        HRV,
        WEIGHT,
        SPO2,
        TEMPERATURE
    }

    init {
        if (preferenceFragmentCompat != null) {
            val requestPermissionResultContract = PermissionController.createRequestPermissionResultContract()
            activityResultLauncher = preferenceFragmentCompat.registerForActivityResult(
                requestPermissionResultContract
            ) { granted: Set<String> -> permissionCallback(granted) }
        } else {
            activityResultLauncher = null
        }
    }

    @SuppressLint("RestrictedApi")
    private fun permissionCallback(granted: Set<String>) {
        if (preferenceFragmentCompat == null) return
        val context = preferenceFragmentCompat.context
        val pref = preferenceFragmentCompat.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_ENABLED)
        if (pref == null) {
            LOG.error("Health Connect Preference is null, cannot proceed with permission callback")
            return
        }
        if (granted.isEmpty()) {
            // All permissions denied
            pref.performClick()
            GB.toast(context, "All Health Connect Permissions denied", Toast.LENGTH_LONG, GB.ERROR)
        } else {
            pref.isEnabled = false
            val healthConnectManualSync =
                preferenceFragmentCompat.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_MANUAL_SYNC)
            val healthConnectSyncStatus =
                preferenceFragmentCompat.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_SYNC_STATUS)

            LOG.info("Resetting Health Connect sync history upon (re-)enabling the connection.")
            try {
                GBApplication.acquireDB().use { db ->
                    db.daoSession.healthConnectSyncStateDao.deleteAll()
                    GB.toast(context, "Health Connect sync history has been reset.", Toast.LENGTH_SHORT, GB.INFO)
                    LOG.info("Health Connect sync history reset successfully.")
                }
            } catch (e: Exception) {
                LOG.error("Failed to reset Health Connect sync history.", e)
                GB.toast(context, "Failed to reset Health Connect sync history.", Toast.LENGTH_LONG, GB.ERROR)
            }

            val healthConnectClient = healthConnectInit(context)
            if (healthConnectClient != null) {
                healthConnectDataSync(context!!, healthConnectClient, { summary, inProgress ->
                    healthConnectSyncStatus?.summary = summary
                    healthConnectManualSync?.isEnabled = !inProgress
                }, null, true)
            }
            healthConnectManualSync?.isVisible = true
            healthConnectSyncStatus?.isVisible = true
            val disableNotice = preferenceFragmentCompat.findPreference<Preference>(GBPrefs.HEALTH_CONNECT_DISABLE_NOTICE)
            disableNotice?.isVisible = true
        }
    }

    private fun addTimestamp(message: String): String {
        return TIME_FORMATTER.format(ZonedDateTime.now()) + ": " + message
    }

    private fun updateSyncStatus(
        message: String,
        inProgress: Boolean,
        summaryCallback: BiConsumer<String, Boolean>?,
        mainHandler: Handler
    ) {
        val summary = addTimestamp(message)
        GBApplication.getPrefs().preferences.edit {
            putString(
                GBPrefs.HEALTH_CONNECT_SYNC_STATUS,
                summary
            )
        }

        summaryCallback?.let {
            mainHandler.post { it.accept(summary, inProgress) }
        }
    }

    @OptIn(DelicateCoroutinesApi::class)
    @JvmOverloads
    fun healthConnectDataSync(
        context: Context,
        healthConnectClient: HealthConnectClient,
        summaryCallback: BiConsumer<String, Boolean>?,
        onFinished: Runnable?,
        forceFullResync: Boolean = false
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        updateSyncStatus("Syncing...", true, summaryCallback, mainHandler)

        GlobalScope.launch(Dispatchers.IO) {
            try {
                val prefs = GBApplication.getPrefs()
                val selectedDevices = prefs.getStringSet("health_connect_devices_multiselect", HashSet(20))

                if (selectedDevices.isNullOrEmpty()) {
                    updateSyncStatus(
                        "No devices selected for Health Connect sync",
                        false,
                        summaryCallback,
                        mainHandler
                    )
                }else {
                    healthConnectDataSyncImp(
                        context,
                        selectedDevices,
                        healthConnectClient,
                        summaryCallback,
                        mainHandler,
                        forceFullResync
                    )
                    updateSyncStatus(
                        "Finished Health Connect Data Sync for all selected devices.",
                        false,
                        summaryCallback,
                        mainHandler
                    )
                }
            } catch (e: Exception) {
                LOG.error("Error during healthConnectDataSyncImp for Health Connect", e)
                updateSyncStatus(
                    "Health Connect Data Sync: " + e.localizedMessage,
                    false,
                    summaryCallback,
                    mainHandler
                )
            } finally {
                onFinished?.run()
            }
        }
    }

    private suspend fun healthConnectDataSyncImp(
        context: Context,
        selectedDevices: Set<String>,
        healthConnectClient: HealthConnectClient,
        summaryCallback: BiConsumer<String, Boolean>?,
        mainHandler: Handler,
        forceFullResync: Boolean
    ) {
        val offset = ZonedDateTime.now(TimeZone.getDefault().toZoneId()).offset

        val manager = GBApplication.app().deviceManager
        val syncIntervalInSeconds: Long = 24 * 60 * 60 // 24 hour chunks
        val lookBackInSeconds: Long = 24 * 60 * 60 // 24 hours look-back for context

        for (targetAddress in selectedDevices) {
            val gbDevice = manager.getDeviceByAddress(targetAddress)
            if (gbDevice == null) {
                LOG.error("Device for address {} not found", targetAddress)
                continue
            }

            val deviceCoordinator = gbDevice.deviceCoordinator
            if (!deviceCoordinator.supportsActivityTracking(gbDevice)) {
                LOG.warn("Device {} doesn't provide activity data", gbDevice.aliasOrName)
                continue
            }

            val device = Device(
                type = when (deviceCoordinator.deviceKind) {
                    DeviceCoordinator.DeviceKind.WATCH -> Device.TYPE_WATCH
                    DeviceCoordinator.DeviceKind.FITNESS_BAND -> Device.TYPE_FITNESS_BAND
                    DeviceCoordinator.DeviceKind.RING -> Device.TYPE_RING
                    DeviceCoordinator.DeviceKind.SCALE -> Device.TYPE_SCALE
                    DeviceCoordinator.DeviceKind.CHEST_STRAP -> Device.TYPE_CHEST_STRAP
                    DeviceCoordinator.DeviceKind.HEAD_MOUNTED -> Device.TYPE_HEAD_MOUNTED
                    DeviceCoordinator.DeviceKind.SMART_DISPLAY -> Device.TYPE_SMART_DISPLAY
                    else -> Device.TYPE_UNKNOWN
                },
                manufacturer = deviceCoordinator.manufacturer,
                model = gbDevice.model
            )

            for (dataType in HealthConnectDataType.entries) {
                val (currentDataTypeStartTs, currentDataTypeEndTs) = try {
                    GBApplication.acquireDB().use { db ->
                        val deviceFromDb = DBHelper.getDevice(gbDevice, db.daoSession)
                        val syncStateDao = db.daoSession.healthConnectSyncStateDao
                        val syncState = if (forceFullResync) {
                            null
                        } else {
                            syncStateDao.queryBuilder()
                                .where(
                                    HealthConnectSyncStateDao.Properties.DeviceId.eq(deviceFromDb.id),
                                    HealthConnectSyncStateDao.Properties.DataType.eq(dataType.name)
                                )
                                .unique()
                        }

                        val startTs = if (syncState != null) {
                            Instant.ofEpochSecond(syncState.lastSyncTimestamp)
                        } else {
                            getFirstSampleTimestamp(deviceCoordinator, gbDevice, db, dataType) ?: continue
                        }
                        val endTs = getLastSampleTimestamp(deviceCoordinator, gbDevice, db, dataType) ?: continue
                        startTs to endTs
                    }
                } catch (e: Exception) {
                    LOG.error(
                        "Error during initial DBAccess for Health Connect for device {} and data type {}",
                        gbDevice.name,
                        dataType,
                        e
                    )
                    continue
                }

                if (currentDataTypeEndTs.isBefore(currentDataTypeStartTs) || currentDataTypeEndTs == currentDataTypeStartTs) {
                    LOG.info("No new data to sync for device {} and data type {}", gbDevice.name, dataType)
                    continue
                }

                val metadata = when (dataType) {
                    HealthConnectDataType.ACTIVITY -> Metadata.activelyRecorded(device)
                    else -> Metadata.autoRecorded(device)
                }

                LOG.info("Overall sync range for {}: {} to {}", gbDevice.name, currentDataTypeStartTs, currentDataTypeEndTs)
                var currentSliceStartTs = currentDataTypeStartTs
                while (currentSliceStartTs.isBefore(currentDataTypeEndTs)) {
                    var currentSliceEndTs = currentSliceStartTs.plusSeconds(syncIntervalInSeconds)
                    if (currentSliceEndTs.isAfter(currentDataTypeEndTs)) {
                        currentSliceEndTs = currentDataTypeEndTs
                    }
                    if (!currentSliceEndTs.isAfter(currentSliceStartTs)) {
                        break
                    }
                    LOG.info("Processing slice for {}: {} to {}", gbDevice.name, currentSliceStartTs, currentSliceEndTs)
                    val summary = "Syncing ${gbDevice.aliasOrName} ${dataType.name}: " +
                            DateTimeFormatter.ISO_LOCAL_DATE_TIME.withZone(ZoneId.systemDefault()).format(currentSliceStartTs) +
                            " to " +
                            DateTimeFormatter.ISO_LOCAL_DATE_TIME.withZone(ZoneId.systemDefault()).format(currentSliceEndTs)

                    updateSyncStatus(summary, true, summaryCallback, mainHandler)

                    val queryStartTs = currentSliceStartTs.minusSeconds(lookBackInSeconds)
                    LOG.info(
                        "Querying Gadgetbridge DB for {} from {} to {}",
                        gbDevice.name,
                        queryStartTs,
                        currentSliceEndTs
                    )
                    logHealthConnectData(healthConnectClient, queryStartTs, currentSliceEndTs)

                    GBApplication.acquireDB().use { db ->
                        when (dataType) {
                            HealthConnectDataType.ACTIVITY -> {
                                val overlappedSamples = getActivitySamples(
                                    db,
                                    gbDevice,
                                    queryStartTs.epochSecond.toInt(),
                                    currentSliceEndTs.epochSecond.toInt()
                                )
                                if (overlappedSamples.isNotEmpty()) {
                                    syncStepsAndHeartRate(offset, overlappedSamples, healthConnectClient, metadata, currentSliceStartTs)
                                    syncWorkouts(context, offset, overlappedSamples, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs)
                                }
                            }
                            HealthConnectDataType.SLEEP -> {
                                val overlappedSamples = getActivitySamples(
                                    db,
                                    gbDevice,
                                    queryStartTs.epochSecond.toInt(),
                                    currentSliceEndTs.epochSecond.toInt()
                                )
                                syncSleep(offset, overlappedSamples, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs)
                            }
                            HealthConnectDataType.VO2MAX -> syncVo2Max(offset, db, gbDevice, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs)
                            HealthConnectDataType.HRV -> syncHrv(offset, db, gbDevice, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs)
                            HealthConnectDataType.WEIGHT -> syncWeight(offset, db, gbDevice, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs)
                            HealthConnectDataType.SPO2 -> syncSpo2(offset, db, gbDevice, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs)
                            HealthConnectDataType.TEMPERATURE -> syncTemperature(offset, db, gbDevice, healthConnectClient, metadata, currentSliceStartTs, currentSliceEndTs)
                        }
                    }
                    currentSliceStartTs = currentSliceEndTs
                }
                try {
                    GBApplication.acquireDB().use { db ->
                        val deviceFromDb = DBHelper.getDevice(gbDevice, db.daoSession)
                        val syncStateDao = db.daoSession.healthConnectSyncStateDao
                        val syncState = nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncState(
                            deviceFromDb.id,
                            dataType.name,
                            currentDataTypeEndTs.epochSecond
                        )
                        LOG.info("Updating sync state for {} and data type {} to {}", gbDevice.name, dataType, currentDataTypeEndTs)
                        syncStateDao.insertOrReplace(syncState)
                    }
                } catch (e: Exception) {
                    LOG.error("Error updating Health Connect sync state for device {}", gbDevice.name, e)
                }
            }
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(HealthConnectUtils::class.java)
        private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss")
        internal const val CHUNK_SIZE = 200

        @JvmStatic
        fun healthConnectInit(context: Context?): HealthConnectClient? {
            if (context == null) return null
            return when (HealthConnectClient.getSdkStatus(context)) {
                HealthConnectClient.SDK_UNAVAILABLE -> {
                    GB.toast(
                        context,
                        "Health Connect not supported on this Android Version",
                        Toast.LENGTH_LONG,
                        GB.ERROR
                    )
                    GB.toast(context, R.string.health_connect_unsupported, Toast.LENGTH_LONG, GB.ERROR)
                    null
                }
                HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> {
                    GB.toast(context, R.string.health_connect_update_required, Toast.LENGTH_LONG, GB.ERROR)
                    null
                }
                else -> HealthConnectClient.getOrCreate(context)
            }
        }

        internal fun getActivitySamples(db: DBHandler, device: GBDevice, tsFrom: Int, tsTo: Int): List<ActivitySample> {
            val provider = device.deviceCoordinator.getSampleProvider(device, db.daoSession)
            return provider.getAllActivitySamples(tsFrom, tsTo)
        }

        private fun getFirstSampleTimestamp(
            deviceCoordinator: DeviceCoordinator,
            device: GBDevice,
            db: DBHandler,
            dataType: HealthConnectDataType
        ): Instant? {
            // Special handling for HRV which has two potential dedicated providers
            if (dataType == HealthConnectDataType.HRV) {
                val summaryProvider = deviceCoordinator.getHrvSummarySampleProvider(device, db.daoSession)
                val valueProvider = deviceCoordinator.getHrvValueSampleProvider(device, db.daoSession)

                // These providers return samples with timestamps in MILLISECONDS
                val summaryTsMilli = summaryProvider?.firstSample?.timestamp?.takeIf { it > 0 }
                val valueTsMilli = valueProvider?.firstSample?.timestamp?.takeIf { it > 0 }

                val earliestMilli = when {
                    summaryTsMilli != null && valueTsMilli != null -> minOf(summaryTsMilli, valueTsMilli)
                    summaryTsMilli != null -> summaryTsMilli
                    else -> valueTsMilli
                }
                return earliestMilli?.let { Instant.ofEpochMilli(it) }
            }

            val provider = getProviderForDataType(deviceCoordinator, device, db, dataType)

            return when (provider) {
                is TimeSampleProvider<*> -> {
                    // Dedicated providers for Spo2, Temp, Weight etc. use TimeSample with MILLISECOND timestamp
                    provider.firstSample?.timestamp?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it) }
                }
                is AbstractSampleProvider<*> -> {
                    // General provider for Activity/Sleep uses ActivitySample with SECOND timestamp
                    provider.firstActivitySample?.timestamp?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it.toLong()) }
                }
                else -> null
            }
        }

        private fun getLastSampleTimestamp(
            deviceCoordinator: DeviceCoordinator,
            device: GBDevice,
            db: DBHandler,
            dataType: HealthConnectDataType
        ): Instant? {
             if (dataType == HealthConnectDataType.HRV) {
                val summaryProvider = deviceCoordinator.getHrvSummarySampleProvider(device, db.daoSession)
                val valueProvider = deviceCoordinator.getHrvValueSampleProvider(device, db.daoSession)

                // These providers return samples with timestamps in MILLISECONDS
                val summaryTsMilli = summaryProvider?.latestSample?.timestamp?.takeIf { it > 0 }
                val valueTsMilli = valueProvider?.latestSample?.timestamp?.takeIf { it > 0 }

                val latestMilli = when {
                    summaryTsMilli != null && valueTsMilli != null -> maxOf(summaryTsMilli, valueTsMilli)
                    summaryTsMilli != null -> summaryTsMilli
                    else -> valueTsMilli
                }
                return latestMilli?.let { Instant.ofEpochMilli(it) }
            }
            val provider = getProviderForDataType(deviceCoordinator, device, db, dataType)
            return when (provider) {
                is TimeSampleProvider<*> -> {
                    // Dedicated providers for Spo2, Temp, Weight etc. use TimeSample with MILLISECOND timestamp
                    provider.latestSample?.timestamp?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it) }
                }
                is AbstractSampleProvider<*> -> {
                    // General provider for Activity/Sleep uses ActivitySample with SECOND timestamp
                    provider.latestActivitySample?.timestamp?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it.toLong()) }
                }
                else -> null
            }
        }

        private fun getProviderForDataType(
            coordinator: DeviceCoordinator,
            device: GBDevice,
            db: DBHandler,
            dataType: HealthConnectDataType
        ): Any? {
            return when (dataType) {
                HealthConnectDataType.ACTIVITY, HealthConnectDataType.SLEEP -> coordinator.getSampleProvider(device, db.daoSession)
                HealthConnectDataType.VO2MAX -> coordinator.getVo2MaxSampleProvider(device, db.daoSession)
                HealthConnectDataType.HRV -> coordinator.getHrvSummarySampleProvider(device, db.daoSession) ?: coordinator.getHrvValueSampleProvider(device, db.daoSession)
                HealthConnectDataType.WEIGHT -> coordinator.getWeightSampleProvider(device, db.daoSession)
                HealthConnectDataType.SPO2 -> coordinator.getSpo2SampleProvider(device, db.daoSession) ?: coordinator.getSampleProvider(device, db.daoSession)
                HealthConnectDataType.TEMPERATURE -> coordinator.getTemperatureSampleProvider(device, db.daoSession) ?: coordinator.getSampleProvider(device, db.daoSession)
            }
        }

        internal suspend fun insertRecords(records: List<Record>, healthConnectClient: HealthConnectClient) {
            if (records.isEmpty()) {
                return
            }
            try {
                healthConnectClient.insertRecords(records)
            } catch (e: Exception) {
                LOG.error("Error inserting records into Health Connect", e)
            }
        }

        private suspend fun logHealthConnectData(
            healthConnectClient: HealthConnectClient,
            start: Instant,
            end: Instant
        ) {
            LOG.info("--- Logging existing Health Connect data from {} to {} ---", start, end)
            logRecords<StepsRecord>(healthConnectClient, ReadRecordsRequest(StepsRecord::class, timeRangeFilter = TimeRangeFilter.between(start, end)), "Steps")
            logRecords<HeartRateRecord>(healthConnectClient, ReadRecordsRequest(HeartRateRecord::class, timeRangeFilter = TimeRangeFilter.between(start, end)), "HeartRate")
            logRecords<ExerciseSessionRecord>(healthConnectClient, ReadRecordsRequest(ExerciseSessionRecord::class, timeRangeFilter = TimeRangeFilter.between(start, end)), "ExerciseSession")
            logRecords<SleepSessionRecord>(healthConnectClient, ReadRecordsRequest(SleepSessionRecord::class, timeRangeFilter = TimeRangeFilter.between(start, end)), "SleepSession")
            logRecords<Vo2MaxRecord>(healthConnectClient, ReadRecordsRequest(Vo2MaxRecord::class, timeRangeFilter = TimeRangeFilter.between(start, end)), "Vo2Max")
            logRecords<HeartRateVariabilityRmssdRecord>(healthConnectClient, ReadRecordsRequest(HeartRateVariabilityRmssdRecord::class, timeRangeFilter = TimeRangeFilter.between(start, end)), "HRV")
            logRecords<WeightRecord>(healthConnectClient, ReadRecordsRequest(WeightRecord::class, timeRangeFilter = TimeRangeFilter.between(start, end)), "Weight")
            logRecords<OxygenSaturationRecord>(healthConnectClient, ReadRecordsRequest(OxygenSaturationRecord::class, timeRangeFilter = TimeRangeFilter.between(start, end)), "SpO2")
            logRecords<BodyTemperatureRecord>(healthConnectClient, ReadRecordsRequest(BodyTemperatureRecord::class, timeRangeFilter = TimeRangeFilter.between(start, end)), "Temperature")
            LOG.info("--- Finished logging existing HealthConnect data ---")
        }

        private suspend fun <T : Record> logRecords(
            healthConnectClient: HealthConnectClient,
            request: ReadRecordsRequest<T>,
            recordType: String
        ) {
            try {
                val response = healthConnectClient.readRecords(request)
                LOG.info("Found {} {} records in Health Connect:", response.records.size, recordType)
                if (response.records.isNotEmpty()) {
                    LOG.debug("First record: {}", response.records.first())
                    LOG.debug("Last record: {}", response.records.last())
                }
            } catch (e: Exception) {
                LOG.error("Error reading $recordType records from Health Connect", e)
            }
        }
    }
}
