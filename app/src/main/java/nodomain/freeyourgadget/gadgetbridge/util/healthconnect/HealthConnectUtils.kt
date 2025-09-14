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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.core.content.edit
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.*
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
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
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncState
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncStateDao
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectPermissionManager.PREF_KEY_LAST_GRANTED_HC_PERMISSIONS
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers.*
import nodomain.freeyourgadget.gadgetbridge.withDbLock
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.function.BiConsumer

class HealthConnectUtils {
    private val LOG = LoggerFactory.getLogger(HealthConnectUtils::class.java)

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
        onFinished: Runnable?
    ) {
        val mainHandler = Handler(Looper.getMainLooper())
        updateSyncStatus(context.getString(R.string.health_connect_syncing), true, summaryCallback, mainHandler)

        GlobalScope.launch(Dispatchers.IO) {
            var syncProcessSuccessful = true
            try {
                val prefs = GBApplication.getPrefs()
                val selectedDevices = prefs.getStringSet("health_connect_devices_multiselect", HashSet(20))
                val grantedPermissions = prefs.preferences.getStringSet(PREF_KEY_LAST_GRANTED_HC_PERMISSIONS, emptySet()) ?: emptySet()

                if (selectedDevices.isNullOrEmpty()) {
                    updateSyncStatus(
                        context.getString(R.string.health_connect_no_devices_selected),
                        false,
                        summaryCallback,
                        mainHandler
                    )
                } else if (grantedPermissions.isEmpty()) {
                    updateSyncStatus(
                        context.getString(R.string.health_connect_no_permissions),
                        false,
                        summaryCallback,
                        mainHandler
                    )
                } else {
                    syncProcessSuccessful = healthConnectDataSyncImp(
                        context,
                        selectedDevices,
                        healthConnectClient,
                        summaryCallback,
                        mainHandler,
                        grantedPermissions
                    )

                    val finalMessage = if (syncProcessSuccessful) {
                        context.getString(R.string.health_connect_finished)
                    } else {
                        context.getString(R.string.health_connect_finished_with_errors)
                    }
                    updateSyncStatus(
                        finalMessage,
                        false,
                        summaryCallback,
                        mainHandler
                    )
                }
            } catch (t: Throwable) {
                LOG.error("Critical error during healthConnectDataSync for Health Connect", t)
                updateSyncStatus(
                    context.getString(R.string.health_connect_exception) + t.localizedMessage,
                    false,
                    summaryCallback,
                    mainHandler
                )
                 // The overall process is considered failed if an exception occurs here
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
        grantedPermissions: Set<String>
    ): Boolean {
        var overallSyncSuccessForAll = true

        val offset = ZonedDateTime.now(TimeZone.getDefault().toZoneId()).offset
        val manager = GBApplication.app().deviceManager
        // syncIntervalInSeconds determines how large each slice of data is.
        // It does NOT mean "sync only once per day". Sync can be triggered more often.
        val syncIntervalInSeconds: Long = 24 * 60 * 60 // 1 day slices
        val lookBackInSeconds: Long = 24 * 60 * 60

        for (targetAddress in selectedDevices) {
            val gbDevice = manager.getDeviceByAddress(targetAddress)
            if (gbDevice == null) {
                LOG.error("Device for address {} not found during sync", targetAddress)
                overallSyncSuccessForAll = false
                continue
            }

            val deviceCoordinator = gbDevice.deviceCoordinator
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

            dataTypeLoop@ for (dataType in HealthConnectPermissionManager.HealthConnectDataType.entries) {
                val permsNeededForThisDataType = HealthConnectPermissionManager.getRequiredPermissionsForDataType(dataType)

                if (permsNeededForThisDataType.none { it in grantedPermissions }) {
                    LOG.info(
                        "Skipping sync for HealthConnectDataType '{}' on device {}: None of the required Health Connect permissions are granted. Needed: {}, Have: {}",
                        dataType.name,
                        gbDevice.name,
                        permsNeededForThisDataType,
                        grantedPermissions.intersect(permsNeededForThisDataType)
                    )
                    continue@dataTypeLoop
                }

                var timestampToPersistForThisDataType: Instant
                val (currentDataTypeStartTsFromDb, currentDataTypeEndTsFromDb) = try {
                     withDbLock { db ->
                        val deviceFromDb = DBHelper.getDevice(gbDevice, db.daoSession)
                        val syncStateDao = db.daoSession.healthConnectSyncStateDao
                        val syncState = syncStateDao.queryBuilder()
                            .where(
                                HealthConnectSyncStateDao.Properties.DeviceId.eq(deviceFromDb.id),
                                HealthConnectSyncStateDao.Properties.DataType.eq(dataType.name)
                            )
                            .unique()

                        val startTs = if (syncState != null) {
                            Instant.ofEpochSecond(syncState.lastSyncTimestamp)
                        } else {
                            getFirstSampleTimestamp(deviceCoordinator, gbDevice, db, dataType) ?: run {
                                LOG.info("No starting point for sync for {} on device {}. Skipping.", dataType.name, gbDevice.name)
                                return@withDbLock null
                            }
                        }
                        val endTs = getLastSampleTimestamp(deviceCoordinator, gbDevice, db, dataType) ?: run {
                            LOG.info("No ending point for sync for {} on device {}. Skipping.", dataType.name, gbDevice.name)
                            return@withDbLock null
                        }
                        Pair(startTs, endTs)
                    }
                } catch (e: Exception) {
                    LOG.error("Error during initial DBAccess for Health Connect for device {} and data type {}", gbDevice.name, dataType, e)
                    overallSyncSuccessForAll = false
                    continue@dataTypeLoop // Skip this data type for this device
                } ?: run {
                    LOG.info("Data sync range (start/end) not determined for {} on device {}. Skipping.", dataType.name, gbDevice.name)
                    // If we had permission but couldn't get timestamps, it might indicate an issue.
                    if (permsNeededForThisDataType.any { it in grantedPermissions }) {
                         // overallSyncSuccessForAll = false; // Potentially too aggressive - could just be no data.
                    }
                    continue@dataTypeLoop
                }
                
                timestampToPersistForThisDataType = currentDataTypeStartTsFromDb


                if (currentDataTypeEndTsFromDb.isBefore(currentDataTypeStartTsFromDb) || currentDataTypeEndTsFromDb == currentDataTypeStartTsFromDb) {
                    LOG.info("No new data to sync for device {} and data type {}. Start: {}, End: {}", gbDevice.name, dataType.name, currentDataTypeStartTsFromDb, currentDataTypeEndTsFromDb)
                    continue@dataTypeLoop
                }

                LOG.info("Proceeding to sync for {}. Overall sync range for {}({}): {} to {}", dataType.name, gbDevice.name, dataType.name, currentDataTypeStartTsFromDb, currentDataTypeEndTsFromDb)

                val metadata = when (dataType) {
                    HealthConnectPermissionManager.HealthConnectDataType.ACTIVITY -> Metadata.activelyRecorded(device)
                    else -> Metadata.autoRecorded(device)
                }
                
                var currentSliceStartTs = currentDataTypeStartTsFromDb

                while (currentSliceStartTs.isBefore(currentDataTypeEndTsFromDb)) {
                    var currentSliceEndTs = currentSliceStartTs.plusSeconds(syncIntervalInSeconds)
                    if (currentSliceEndTs.isAfter(currentDataTypeEndTsFromDb)) {
                        currentSliceEndTs = currentDataTypeEndTsFromDb
                    }
                    if (!currentSliceEndTs.isAfter(currentSliceStartTs)) {
                        LOG.warn("Skipping sync slice for {}({}) as start and end are not distinct: {} to {}", gbDevice.name, dataType.name, currentSliceStartTs, currentSliceEndTs)
                        break 
                    }
                    LOG.info("Processing slice for {}({}): {} to {}", gbDevice.name, dataType.name, currentSliceStartTs, currentSliceEndTs)
                    val summary = "Syncing ${gbDevice.aliasOrName} ${dataType.name}: " +
                            DateTimeFormatter.ISO_LOCAL_DATE_TIME.withZone(ZoneId.systemDefault()).format(currentSliceStartTs) +
                            " to " +
                            DateTimeFormatter.ISO_LOCAL_DATE_TIME.withZone(ZoneId.systemDefault()).format(currentSliceEndTs)

                    updateSyncStatus(summary, true, summaryCallback, mainHandler)

                    val queryStartTs = currentSliceStartTs.minusSeconds(lookBackInSeconds) // Lookback for GB queries
                    LOG.info("Querying Gadgetbridge DB for {}({}) from {} to {}", gbDevice.name, dataType.name, queryStartTs, currentSliceEndTs)
                    
                    var sliceSuccess = false
                    withDbLock { db -> // DB lock for reading samples and calling syncers
                        sliceSuccess = when (dataType) {
                            HealthConnectPermissionManager.HealthConnectDataType.ACTIVITY -> {
                                val overlappedSamples = getActivitySamples(db, gbDevice, queryStartTs.epochSecond.toInt(), currentSliceEndTs.epochSecond.toInt())
                                if (overlappedSamples.isEmpty()) true // No data for this slice is not an error
                                else {
                                    val stepsSuccess = StepsSyncer.sync(
                                        healthConnectClient = healthConnectClient,
                                        gbDevice = gbDevice,
                                        metadata = metadata,
                                        offset = offset,
                                        sliceStartBoundary = currentSliceStartTs,
                                        sliceEndBoundary = currentSliceEndTs,
                                        grantedPermissions = grantedPermissions,
                                        deviceSamples = overlappedSamples
                                    )
                                    val hrSuccess = HeartRateSyncer.sync(
                                        healthConnectClient = healthConnectClient,
                                        gbDevice = gbDevice,
                                        metadata = metadata,
                                        offset = offset,
                                        sliceStartBoundary = currentSliceStartTs,
                                        sliceEndBoundary = currentSliceEndTs,
                                        grantedPermissions = grantedPermissions,
                                        deviceSamples = overlappedSamples
                                    )
                                    var workoutSuccess = true
                                    if (deviceCoordinator.supportsActivityTracks(gbDevice)) {
                                        workoutSuccess = WorkoutSyncer.sync(
                                            healthConnectClient = healthConnectClient,
                                            gbDevice = gbDevice,
                                            metadata = metadata,
                                            offset = offset,
                                            sliceStartBoundary = currentSliceStartTs,
                                            sliceEndBoundary = currentSliceEndTs,
                                            grantedPermissions = grantedPermissions,
                                            deviceSamples = overlappedSamples,
                                            context = context
                                        )
                                    }
                                    stepsSuccess && hrSuccess && workoutSuccess // All must succeed
                                }
                            }
                            HealthConnectPermissionManager.HealthConnectDataType.SLEEP -> {
                                val overlappedSamples = getActivitySamples(db, gbDevice, queryStartTs.epochSecond.toInt(), currentSliceEndTs.epochSecond.toInt())
                                if (overlappedSamples.isEmpty()) true
                                else SleepSyncer.sync(
                                    healthConnectClient = healthConnectClient,
                                    gbDevice = gbDevice,
                                    metadata = metadata,
                                    offset = offset,
                                    sliceStartBoundary = currentSliceStartTs,
                                    sliceEndBoundary = currentSliceEndTs,
                                    grantedPermissions = grantedPermissions,
                                    deviceSamples = overlappedSamples
                                )
                            }
                            HealthConnectPermissionManager.HealthConnectDataType.VO2MAX -> Vo2MaxSyncer.sync(
                                healthConnectClient = healthConnectClient,
                                gbDevice = gbDevice,
                                metadata = metadata,
                                offset = offset,
                                sliceStartBoundary = currentSliceStartTs,
                                sliceEndBoundary = currentSliceEndTs,
                                grantedPermissions = grantedPermissions,
                                db = db
                            )
                            HealthConnectPermissionManager.HealthConnectDataType.HRV -> HrvSyncer.sync(
                                healthConnectClient = healthConnectClient,
                                gbDevice = gbDevice,
                                metadata = metadata,
                                offset = offset,
                                sliceStartBoundary = currentSliceStartTs,
                                sliceEndBoundary = currentSliceEndTs,
                                grantedPermissions = grantedPermissions,
                                db = db
                            )
                            HealthConnectPermissionManager.HealthConnectDataType.WEIGHT -> WeightSyncer.sync(
                                healthConnectClient = healthConnectClient,
                                gbDevice = gbDevice,
                                metadata = metadata,
                                offset = offset,
                                sliceStartBoundary = currentSliceStartTs,
                                sliceEndBoundary = currentSliceEndTs,
                                grantedPermissions = grantedPermissions,
                                db = db
                            )
                            HealthConnectPermissionManager.HealthConnectDataType.SPO2 -> Spo2Syncer.sync(
                                healthConnectClient = healthConnectClient,
                                gbDevice = gbDevice,
                                metadata = metadata,
                                offset = offset,
                                sliceStartBoundary = currentSliceStartTs,
                                sliceEndBoundary = currentSliceEndTs,
                                grantedPermissions = grantedPermissions,
                                db = db
                            )
                            HealthConnectPermissionManager.HealthConnectDataType.TEMPERATURE -> TemperatureSyncer.sync(
                                healthConnectClient = healthConnectClient,
                                gbDevice = gbDevice,
                                metadata = metadata,
                                offset = offset,
                                sliceStartBoundary = currentSliceStartTs,
                                sliceEndBoundary = currentSliceEndTs,
                                grantedPermissions = grantedPermissions,
                                db = db
                            )
                        }
                    } // End withDbLock

                    if (sliceSuccess) {
                        timestampToPersistForThisDataType = currentSliceEndTs
                        currentSliceStartTs = currentSliceEndTs // Advance to next slice
                    } else {
                        LOG.warn("Failed to process slice for {}({}) from {} to {}. Will not process further slices for this data type in this run.", gbDevice.name, dataType.name, currentSliceStartTs, currentSliceEndTs)
                        overallSyncSuccessForAll = false // Mark overall sync as failed
                        break // Stop processing slices for this data type
                    }
                } // End while loop for slices

                try {
                    withDbLock { db ->
                        val deviceFromDb = DBHelper.getDevice(gbDevice, db.daoSession)
                        val syncStateDao = db.daoSession.healthConnectSyncStateDao
                        val syncState = HealthConnectSyncState(
                            deviceFromDb.id,
                            dataType.name,
                            timestampToPersistForThisDataType.epochSecond // Use the correctly tracked timestamp
                        )

                        LOG.info("Updating Health Connect sync state for device {}, data type {} to timestamp: {}", gbDevice.name, dataType.name, timestampToPersistForThisDataType)
                        syncStateDao.insertOrReplace(syncState)
                    }
                } catch (e: Exception) {
                    LOG.error("Error updating Health Connect sync state for device {}, data type {}: {}", gbDevice.name, dataType.name, e.localizedMessage, e)
                    overallSyncSuccessForAll = false
                }
            } // End dataTypeLoop
        } // End device loop
        return overallSyncSuccessForAll
    }

    companion object {
        private val CompanionLogger = LoggerFactory.getLogger(HealthConnectUtils::class.java)
        private val TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss")
        internal const val CHUNK_SIZE = 200 // Max records per Health Connect insertion batch
        internal const val MAX_SAMPLES_PER_HEART_RATE_RECORD = 1000 // Max samples within a single HeartRateRecord (approx HC limit)


        internal fun getActivitySamples(db: DBHandler, device: GBDevice, tsFrom: Int, tsTo: Int): List<ActivitySample> {
            val provider = device.deviceCoordinator.getSampleProvider(device, db.daoSession)
            if (provider == null) { 
                CompanionLogger.error("getSampleProvider for ACTIVITY/SLEEP returned null for device {}", device.name)
                return emptyList() // Return empty list on error
            }
            return provider.getAllActivitySamples(tsFrom, tsTo)
        }

        private fun getFirstSampleTimestamp(
            deviceCoordinator: DeviceCoordinator,
            device: GBDevice,
            db: DBHandler,
            dataType: HealthConnectPermissionManager.HealthConnectDataType
        ): Instant? {
            if (dataType == HealthConnectPermissionManager.HealthConnectDataType.HRV) {
                val summaryProvider = deviceCoordinator.getHrvSummarySampleProvider(device, db.daoSession)
                val valueProvider = deviceCoordinator.getHrvValueSampleProvider(device, db.daoSession)

                val summaryTsMilliFiltered = summaryProvider?.firstSample?.timestamp?.takeIf { it > 0 }
                val valueTsMilliFiltered = valueProvider?.firstSample?.timestamp?.takeIf { it > 0 }

                val earliestMilli = when {
                    summaryTsMilliFiltered != null && valueTsMilliFiltered != null -> minOf(summaryTsMilliFiltered, valueTsMilliFiltered)
                    summaryTsMilliFiltered != null -> summaryTsMilliFiltered
                    else -> valueTsMilliFiltered
                }
                return earliestMilli?.let { Instant.ofEpochMilli(it) }
            }

            val provider = getProviderForDataType(deviceCoordinator, device, db, dataType)

            return when (provider) {
                is TimeSampleProvider<*> -> {
                    provider.firstSample?.timestamp?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it) }
                }
                is AbstractSampleProvider<*> -> { // For ActivitySample based providers
                    provider.firstActivitySample?.timestamp?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it.toLong()) }
                }
                else -> {
                    CompanionLogger.error("No suitable provider found or provider is null for getFirstSampleTimestamp, dataType: {}, device: {}", dataType, device.name)
                    null
                }
            }
        }

        private fun getLastSampleTimestamp(
            deviceCoordinator: DeviceCoordinator,
            device: GBDevice,
            db: DBHandler,
            dataType: HealthConnectPermissionManager.HealthConnectDataType
        ): Instant? {
             if (dataType == HealthConnectPermissionManager.HealthConnectDataType.HRV) {
                val summaryProvider = deviceCoordinator.getHrvSummarySampleProvider(device, db.daoSession)
                val valueProvider = deviceCoordinator.getHrvValueSampleProvider(device, db.daoSession)

                val summaryTsMilliFiltered = summaryProvider?.latestSample?.timestamp?.takeIf { it > 0 }
                val valueTsMilliFiltered = valueProvider?.latestSample?.timestamp?.takeIf { it > 0 }

                val latestMilli = when {
                    summaryTsMilliFiltered != null && valueTsMilliFiltered != null -> maxOf(summaryTsMilliFiltered, valueTsMilliFiltered)
                    summaryTsMilliFiltered != null -> summaryTsMilliFiltered
                    else -> valueTsMilliFiltered
                }
                return latestMilli?.let { Instant.ofEpochMilli(it) }
            }
            val provider = getProviderForDataType(deviceCoordinator, device, db, dataType)
            return when (provider) {
                is TimeSampleProvider<*> -> {
                    provider.latestSample?.timestamp?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it) }
                }
                is AbstractSampleProvider<*> -> { // For ActivitySample based providers
                    provider.latestActivitySample?.timestamp?.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it.toLong()) }
                }
                else -> {
                    CompanionLogger.error("No suitable provider found or provider is null for getLastSampleTimestamp, dataType: {}, device: {}", dataType, device.name)
                    null
                }
            }
        }

        private fun getProviderForDataType(
            coordinator: DeviceCoordinator,
            device: GBDevice,
            db: DBHandler,
            dataType: HealthConnectPermissionManager.HealthConnectDataType
        ): Any? { // Return type is Any? as providers have different base types
            return when (dataType) {
                HealthConnectPermissionManager.HealthConnectDataType.ACTIVITY, HealthConnectPermissionManager.HealthConnectDataType.SLEEP -> coordinator.getSampleProvider(device, db.daoSession)
                HealthConnectPermissionManager.HealthConnectDataType.VO2MAX -> coordinator.getVo2MaxSampleProvider(device, db.daoSession)
                // For HRV, either summary or value provider can be used, prefer summary if available
                HealthConnectPermissionManager.HealthConnectDataType.HRV -> coordinator.getHrvSummarySampleProvider(device, db.daoSession) ?: coordinator.getHrvValueSampleProvider(device, db.daoSession)
                HealthConnectPermissionManager.HealthConnectDataType.WEIGHT -> coordinator.getWeightSampleProvider(device, db.daoSession)
                // For SpO2 and Temperature, there might be a specific provider or fallback to general sample provider
                HealthConnectPermissionManager.HealthConnectDataType.SPO2 -> coordinator.getSpo2SampleProvider(device, db.daoSession) // Potentially add fallback if needed: ?: coordinator.getSampleProvider(device, db.daoSession)
                HealthConnectPermissionManager.HealthConnectDataType.TEMPERATURE -> coordinator.getTemperatureSampleProvider(device, db.daoSession) // Potentially add fallback: ?: coordinator.getSampleProvider(device, db.daoSession)
            }
        }

        internal suspend fun insertRecords(records: List<Record>, healthConnectClient: HealthConnectClient): Boolean {
            if (records.isEmpty()) {
                return true
            }
            return try {
                healthConnectClient.insertRecords(records)
                CompanionLogger.debug("Successfully inserted {} records into Health Connect.", records.size)
                true
            } catch (e: Exception) {
                CompanionLogger.error("Error inserting records into Health Connect: ${e.javaClass.simpleName} - ${e.localizedMessage}", e)
                false
            }
        }
    }
}