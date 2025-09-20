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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect.syncers

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Temperature
import androidx.health.connect.client.units.TemperatureDelta
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

private val LOG = LoggerFactory.getLogger("TemperatureSyncer")

private const val MIN_PLAUSIBLE_BODY_TEMP_C = 25.0
private const val MAX_PLAUSIBLE_BODY_TEMP_C = 45.0
private const val MIN_PLAUSIBLE_SKIN_TEMP_C = 15.0
private const val MAX_PLAUSIBLE_SKIN_TEMP_C = 45.0
private const val DEFAULT_SKIN_BASELINE_C = 33.0

// Helper class to manage dynamic baseline calculation per device
private class SkinBaselineHelper(private val deviceAddress: String) {
    // Stores averages for up to the last 3 relevant days. Key is the start of the day (Instant).
    private val dailyAverages = LinkedHashMap<Instant, Double>() // Oldest to newest
    var currentCalculatedBaseline: Double = DEFAULT_SKIN_BASELINE_C
        private set

    suspend fun getBaselineForDay(dayToProcess: Instant, gbDevice: GBDevice): Double {
        val targetDayStart = dayToProcess.truncatedTo(ChronoUnit.DAYS)

        // 1. Ensure the average for targetDayStart is in our map if it hasn't been processed yet
        if (!dailyAverages.containsKey(targetDayStart)) {
            try {
                val dayEnd = targetDayStart.plus(1, ChronoUnit.DAYS)
                LOG.debug("SkinBaselineHelper for '$deviceAddress': Fetching samples for day $targetDayStart to $dayEnd.")

                val samplesForDay: List<TemperatureSample> = GBApplication.acquireDB().use { db ->
                    val tempProvider = gbDevice.deviceCoordinator.getTemperatureSampleProvider(gbDevice, db.daoSession)
                    if (tempProvider == null) {
                        LOG.warn("SkinBaselineHelper for '$deviceAddress': TemperatureSampleProvider not found. Cannot calculate daily average for $targetDayStart.")
                        return@use emptyList<TemperatureSample>()
                    }
                    // Assuming getAllSamples returns List<TemperatureSample?> or List<TemperatureSample>
                    tempProvider.getAllSamples(targetDayStart.toEpochMilli(), dayEnd.toEpochMilli()) ?: emptyList()
                }

                val skinSamplesForDay = samplesForDay.filterNotNull().filter {
                    val tempC = it.temperature.toDouble()
                    it.temperatureType == TemperatureSample.TYPE_SKIN && tempC >= MIN_PLAUSIBLE_SKIN_TEMP_C && tempC <= MAX_PLAUSIBLE_SKIN_TEMP_C
                }

                if (skinSamplesForDay.isNotEmpty()) {
                    val avgForDay = skinSamplesForDay.map { it.temperature.toDouble() }.average()
                    dailyAverages[targetDayStart] = avgForDay // Add or update
                    LOG.debug("SkinBaselineHelper for '$deviceAddress': Calculated avg for $targetDayStart: $avgForDay°C from ${skinSamplesForDay.size} samples.")
                } else {
                    LOG.debug("SkinBaselineHelper for '$deviceAddress': No valid skin samples for $targetDayStart.")
                }
            } catch (e: Exception) {
                LOG.error("SkinBaselineHelper for '$deviceAddress': Error fetching/processing samples for day $targetDayStart.", e)
            }
        }

        // 2. Prune dailyAverages to keep only up to the last 3 days ending on or before targetDayStart
        val threeDayWindowStart = targetDayStart.minus(2, ChronoUnit.DAYS)
        val iterator = dailyAverages.entries.iterator()
        while(iterator.hasNext()){
            val entry = iterator.next()
            if(entry.key.isBefore(threeDayWindowStart) || entry.key.isAfter(targetDayStart)){
                iterator.remove()
            }
        }
        val sortedKeys = dailyAverages.keys.sortedDescending().take(3)
        val tempMap = LinkedHashMap<Instant, Double>()
        for(key in sortedKeys.sorted()){ 
            dailyAverages[key]?.let { tempMap[key] = it }
        }
        dailyAverages.clear()
        dailyAverages.putAll(tempMap)

        // 3. Calculate the new baseline using up to 3 components
        val actualValues = dailyAverages.values.toList()

        currentCalculatedBaseline = if (actualValues.isEmpty()) {
            DEFAULT_SKIN_BASELINE_C
        } else {
            val sumActuals = actualValues.sum()
            val countActuals = actualValues.size
            (sumActuals + DEFAULT_SKIN_BASELINE_C * (3 - countActuals)) / 3.0
        }
        LOG.debug("SkinBaselineHelper for '$deviceAddress': New baseline for $targetDayStart: $currentCalculatedBaseline°C (based on ${actualValues.size} daily avgs: $actualValues)")
        return currentCalculatedBaseline
    }
}

internal object TemperatureSyncer : HealthConnectSyncer {
    private val baselineHelperCachePerDevice = mutableMapOf<String, SkinBaselineHelper>()

    override suspend fun sync(
        healthConnectClient: HealthConnectClient,
        gbDevice: GBDevice,
        metadata: Metadata,
        offset: ZoneOffset,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        grantedPermissions: Set<String>,
        deviceSamples: List<ActivitySample>?,
        context: Context?
    ): Boolean {
        val deviceName = gbDevice.aliasOrName
        val deviceAddress = gbDevice.address

        val canWriteBodyTemp = HealthPermission.getWritePermission(BodyTemperatureRecord::class) in grantedPermissions
        val canWriteSkinTemp = HealthPermission.getWritePermission(SkinTemperatureRecord::class) in grantedPermissions

        if (!canWriteBodyTemp && !canWriteSkinTemp) {
            LOG.info("Skipping Temperature sync for device '$deviceName'; relevant permissions (Body, Skin) not granted.")
            return true
        }

        val samples: List<TemperatureSample> = try {
            GBApplication.acquireDB().use { db ->
                val provider = gbDevice.deviceCoordinator.getTemperatureSampleProvider(gbDevice, db.daoSession)
                if (provider == null) {
                    LOG.warn("TemperatureSampleProvider not found for device '$deviceName'. Skipping Temperature sync for slice $sliceStartBoundary to $sliceEndBoundary.")
                    return@use emptyList<TemperatureSample>()
                }
                provider.getAllSamples(sliceStartBoundary.toEpochMilli(), sliceEndBoundary.toEpochMilli()) ?: emptyList()
            }
        } catch (e: Exception) {
            LOG.error("Error fetching temperature samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.", e)
            return false // Indicate failure for this slice
        }

        if (samples.isEmpty()) {
            LOG.info("No temperature samples found for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
            return true
        }

        val bodySamples = samples.filter { it.temperatureType == TemperatureSample.TYPE_BODY }
        val skinSamples = samples.filter { it.temperatureType == TemperatureSample.TYPE_SKIN }
        LOG.info("Found ${samples.size} temperature samples for '$deviceName': ${bodySamples.size} body, ${skinSamples.size} skin, in slice $sliceStartBoundary to $sliceEndBoundary.")

        val recordsToInsert = mutableListOf<Record>()

        if (canWriteBodyTemp && bodySamples.isNotEmpty()) {
            LOG.info("Processing ${bodySamples.size} body temperature samples for '$deviceName'.")
            for (sample in bodySamples) {
                val sampleTemp = sample.temperature.toDouble()
                if (sampleTemp < MIN_PLAUSIBLE_BODY_TEMP_C || sampleTemp > MAX_PLAUSIBLE_BODY_TEMP_C) {
                    LOG.debug("Skipping Body Temperature sample for device '$deviceName' at ${Instant.ofEpochMilli(sample.timestamp)} due to implausible value: ${sample.temperature}°C.")
                    continue
                }
                val timestamp = Instant.ofEpochMilli(sample.timestamp)
                if (!timestamp.isBefore(sliceStartBoundary) && timestamp.isBefore(sliceEndBoundary)) {
                    recordsToInsert.add(
                        BodyTemperatureRecord(
                            time = timestamp,
                            zoneOffset = offset,
                            temperature = Temperature.celsius(sampleTemp),
                            measurementLocation = sample.temperatureLocation,
                            metadata = metadata
                        )
                    )
                } else {
                    LOG.debug("Skipping Body Temperature sample for device '$deviceName' at $timestamp (value: ${sample.temperature}°C) as it's outside slice $sliceStartBoundary - $sliceEndBoundary.")
                }
            }
        } else if (bodySamples.isNotEmpty()) {
            LOG.info("Skipping BodyTemperatureRecord sync for ${bodySamples.size} samples for '$deviceName'; specific permission not granted.")
        }

        if (canWriteSkinTemp && skinSamples.isNotEmpty()) {
            LOG.info("Processing ${skinSamples.size} skin temperature samples for '$deviceName'.")
            
            val baselineHelper = baselineHelperCachePerDevice.getOrPut(deviceAddress) {
                LOG.info("Creating new SkinBaselineHelper for device '$deviceName' ($deviceAddress).")
                SkinBaselineHelper(deviceAddress)
            }
            val baselineForCurrentRecord = baselineHelper.getBaselineForDay(sliceStartBoundary, gbDevice)

            val validSkinSamplesInSlice = skinSamples.filter {
                val ts = Instant.ofEpochMilli(it.timestamp)
                val tempC = it.temperature.toDouble()
                (tempC >= MIN_PLAUSIBLE_SKIN_TEMP_C && tempC <= MAX_PLAUSIBLE_SKIN_TEMP_C) &&
                        (!ts.isBefore(sliceStartBoundary) && ts.isBefore(sliceEndBoundary))
            }.sortedBy { it.timestamp }

            if (validSkinSamplesInSlice.isNotEmpty()) {
                val recordStartTime = Instant.ofEpochMilli(validSkinSamplesInSlice.first().timestamp)
                val recordEndTime = Instant.ofEpochMilli(validSkinSamplesInSlice.last().timestamp).plusMillis(1)

                val deltas = validSkinSamplesInSlice.map {
                    SkinTemperatureRecord.Delta(
                        time = Instant.ofEpochMilli(it.timestamp),
                        delta = TemperatureDelta.celsius(it.temperature.toDouble() - baselineForCurrentRecord)
                    )
                }
                if (deltas.isNotEmpty()) {
                    recordsToInsert.add(
                        SkinTemperatureRecord(
                            startTime = recordStartTime,
                            startZoneOffset = offset,
                            endTime = recordEndTime,
                            endZoneOffset = offset,
                            deltas = deltas,
                            baseline = Temperature.celsius(baselineForCurrentRecord),
                            metadata = metadata
                        )
                    )
                }
            } else {
                LOG.info("No valid skin temperature samples (plausible and within slice) found for '$deviceName' in slice $sliceStartBoundary - $sliceEndBoundary.")
            }
        } else if (skinSamples.isNotEmpty()) {
            LOG.info("Skipping SkinTemperatureRecord sync for ${skinSamples.size} samples for '$deviceName'; specific permission not granted.")
        }

        if (recordsToInsert.isEmpty()) {
            LOG.info("No temperature records (Body/Skin) to insert for '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary after filtering and permission checks.")
            return true
        }

        LOG.info("Attempting to insert ${recordsToInsert.size} TemperatureRecord(s) (Body/Skin) for '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        if (!HealthConnectUtils.insertRecords(recordsToInsert, healthConnectClient)) {
            LOG.warn("Failed to insert Temperature records (Body/Skin) into Health Connect for '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary. Marking slice as failed.")
            return false
        }

        LOG.info("Successfully inserted TemperatureRecord(s) (Body/Skin) for '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        return true
    }
}
