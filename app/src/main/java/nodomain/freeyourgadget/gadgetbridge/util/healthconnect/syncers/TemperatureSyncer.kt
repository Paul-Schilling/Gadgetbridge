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

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Temperature
import androidx.health.connect.client.units.TemperatureDelta
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import android.content.Context

private val LOG = LoggerFactory.getLogger("TemperatureSyncer")

// Define plausible temperature ranges once
private const val MIN_PLAUSIBLE_BODY_TEMP_C = 25.0
private const val MAX_PLAUSIBLE_BODY_TEMP_C = 45.0
private const val MIN_PLAUSIBLE_SKIN_TEMP_C = 15.0
private const val MAX_PLAUSIBLE_SKIN_TEMP_C = 45.0
private const val DEFAULT_SKIN_BASELINE_C = 33.0

internal object TemperatureSyncer : HealthConnectSyncer {
    private var baselineCache: Pair<Instant, Double>? = null

    override suspend fun sync(
        healthConnectClient: HealthConnectClient,
        gbDevice: GBDevice,
        metadata: Metadata,
        offset: ZoneOffset,
        sliceStartBoundary: Instant,
        sliceEndBoundary: Instant,
        grantedPermissions: Set<String>,
        db: DBHandler?,
        deviceSamples: List<ActivitySample>?,
        context: Context?
    ): Boolean {
        require(db != null) { "DBHandler must be provided for TemperatureSyncer." }
        // deviceSamples and context are not used by this syncer.

        val deviceName = gbDevice.name

        val canWriteBodyTemp = HealthPermission.getWritePermission(BodyTemperatureRecord::class) in grantedPermissions
        val canWriteSkinTemp = HealthPermission.getWritePermission(SkinTemperatureRecord::class) in grantedPermissions

        if (!canWriteBodyTemp && !canWriteSkinTemp) {
            LOG.info("Skipping Temperature sync for device '$deviceName'; relevant permissions (Body, Skin) not granted.")
            return true
        }

        val provider = gbDevice.deviceCoordinator.getTemperatureSampleProvider(gbDevice, db.daoSession)
        if (provider == null) {
            LOG.warn("TemperatureSampleProvider not found for device '$deviceName'. Skipping Temperature sync for slice $sliceStartBoundary to $sliceEndBoundary.")
            return true
        }

        val samples: List<TemperatureSample>
        try {
            @Suppress("UNCHECKED_CAST")
            samples = provider.getAllSamples(sliceStartBoundary.toEpochMilli(), sliceEndBoundary.toEpochMilli()) as List<TemperatureSample>
        } catch (e: Exception) {
            LOG.error("Error fetching temperature samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.", e)
            return false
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
            val dayOfSlice = sliceStartBoundary.truncatedTo(ChronoUnit.DAYS)
            var baselineTempC: Double

            try {
                baselineTempC = if (baselineCache?.first == dayOfSlice) {
                    LOG.debug("Using cached baseline skin temperature for device '$deviceName' for day $dayOfSlice: ${baselineCache!!.second}°C.")
                    baselineCache!!.second
                } else {
                    val baselineEnd = dayOfSlice
                    val baselineStart = baselineEnd.minus(3, ChronoUnit.DAYS)
                    LOG.debug("Calculating baseline skin temperature for device '$deviceName' for day $dayOfSlice (from $baselineStart to $baselineEnd).")

                    @Suppress("UNCHECKED_CAST")
                    val previousAllSamples = provider.getAllSamples(baselineStart.toEpochMilli(), baselineEnd.toEpochMilli()) as List<TemperatureSample>
                    val previousSkinSamples = previousAllSamples.filter {
                        val tempC = it.temperature.toDouble()
                        it.temperatureType == TemperatureSample.TYPE_SKIN && tempC >= MIN_PLAUSIBLE_SKIN_TEMP_C && tempC <= MAX_PLAUSIBLE_SKIN_TEMP_C
                    }

                    val calculatedBaseline = if (previousSkinSamples.isEmpty()) {
                        DEFAULT_SKIN_BASELINE_C
                    } else {
                        previousSkinSamples.map { it.temperature.toDouble() }.average()
                    }
                    LOG.info("Calculated baseline skin temperature for device '$deviceName' for day $dayOfSlice: $calculatedBaseline°C from ${previousSkinSamples.size} valid samples.")
                    baselineCache = dayOfSlice to calculatedBaseline // Update cache
                    calculatedBaseline
                }
            } catch (e: Exception) {
                LOG.error("Error calculating baseline skin temperature for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary. Using default.", e)
                baselineTempC = DEFAULT_SKIN_BASELINE_C
            }

            val validSkinSamplesInSlice = skinSamples.filter {
                val ts = Instant.ofEpochMilli(it.timestamp)
                val tempC = it.temperature.toDouble()
                (tempC >= MIN_PLAUSIBLE_SKIN_TEMP_C && tempC <= MAX_PLAUSIBLE_SKIN_TEMP_C) &&
                        (!ts.isBefore(sliceStartBoundary) && ts.isBefore(sliceEndBoundary))
            }

            if (validSkinSamplesInSlice.isNotEmpty()) {
                val recordStartTime = Instant.ofEpochMilli(validSkinSamplesInSlice.first().timestamp)
                // Ensure end time is after start time, at least by 1ms for HC.
                // The last sample's timestamp could be the same as the first if there's only one.
                var recordEndTime = Instant.ofEpochMilli(validSkinSamplesInSlice.last().timestamp)
                if (!recordEndTime.isAfter(recordStartTime)) {
                     recordEndTime = recordStartTime.plusMillis(1)
                }


                if (recordEndTime.isAfter(recordStartTime)) {
                    val deltas = validSkinSamplesInSlice.map {
                        SkinTemperatureRecord.Delta(
                            time = Instant.ofEpochMilli(it.timestamp),
                            delta = TemperatureDelta.celsius(it.temperature.toDouble() - baselineTempC)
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
                                baseline = Temperature.celsius(baselineTempC),
                                metadata = metadata
                            )
                        )
                    }
                } else {
                    LOG.warn("Skipping skin temperature record creation for '$deviceName' as start time $recordStartTime is not before end time $recordEndTime even after adjustment.")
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