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
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.devices.SampleProvider
import nodomain.freeyourgadget.gadgetbridge.model.HrvSummarySample
import nodomain.freeyourgadget.gadgetbridge.model.HrvValueSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import android.content.Context

private val LOG = LoggerFactory.getLogger("HrvSyncer")

internal object HrvSyncer : HealthConnectSyncer {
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
        require(db != null) { "DBHandler must be provided for HrvSyncer." }
        // deviceSamples and context are not used by this syncer, so they are ignored.

        val deviceName = gbDevice.name

        if (HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class) !in grantedPermissions) {
            LOG.info("Skipping HRV sync for device '$deviceName'; HeartRateVariabilityRmssdRecord permission not granted.")
            return true
        }

        val recordsToInsert = mutableListOf<Record>()
        val coordinator = gbDevice.deviceCoordinator

        @Suppress("UNCHECKED_CAST")
        val summaryProvider = coordinator.getHrvSummarySampleProvider(gbDevice, db.daoSession)
            as? SampleProvider<HrvSummarySample>

        if (summaryProvider != null) {
            LOG.info("Attempting HRV sync with Summary Provider for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
            val summarySamples: List<HrvSummarySample> = try {
                // Corrected call
                summaryProvider.getAllActivitySamples(sliceStartBoundary.epochSecond.toInt(), sliceEndBoundary.epochSecond.toInt()) as List<HrvSummarySample>
            } catch (e: Exception) {
                LOG.error("Error fetching HRV summary samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.", e)
                return false
            }

            if (summarySamples.isNotEmpty()) {
                LOG.info("Found ${summarySamples.size} HRV summary samples for device '$deviceName'.")
                for (sample in summarySamples) {
                    if (sample.lastNightAverage > 0) {
                        val timestamp = Instant.ofEpochMilli(sample.timestamp)
                        if (!timestamp.isBefore(sliceStartBoundary) && timestamp.isBefore(sliceEndBoundary)) {
                            recordsToInsert.add(
                                HeartRateVariabilityRmssdRecord(
                                    time = timestamp,
                                    zoneOffset = offset,
                                    heartRateVariabilityMillis = sample.lastNightAverage.toDouble(),
                                    metadata = metadata
                                )
                            )
                        } else {
                            LOG.debug("Skipping HRV summary sample for device '$deviceName' at $timestamp (value: ${sample.lastNightAverage}) as it's outside the slice $sliceStartBoundary - $sliceEndBoundary.")
                        }
                    } else {
                        LOG.debug("Skipping HRV summary sample for device '$deviceName' at ${Instant.ofEpochMilli(sample.timestamp)} due to non-positive value: ${sample.lastNightAverage}.")
                    }
                }
            } else {
                LOG.info("No HRV summary samples found for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
            }
        } else {
            LOG.info("HRV Summary Provider not available for device '$deviceName'.")
        }

        if (recordsToInsert.isEmpty()) {
            LOG.info("No records from HRV Summary Provider (or provider not available) for device '$deviceName'. Attempting with HRV Value Provider.")
            @Suppress("UNCHECKED_CAST")
            val valueProvider = coordinator.getHrvValueSampleProvider(gbDevice, db.daoSession)
                as? SampleProvider<HrvValueSample>

            if (valueProvider != null) {
                val valueSamples: List<HrvValueSample> = try {
                    // Corrected call
                    valueProvider.getAllActivitySamples(sliceStartBoundary.epochSecond.toInt(), sliceEndBoundary.epochSecond.toInt()) as List<HrvValueSample>
                } catch (e: Exception) {
                    LOG.error("Error fetching HRV value samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.", e)
                    return false
                }

                if (valueSamples.isNotEmpty()) {
                    val validValuesInSlice = valueSamples
                        .filter { sample -> Instant.ofEpochMilli(sample.timestamp).let { ts -> !ts.isBefore(sliceStartBoundary) && ts.isBefore(sliceEndBoundary) } && sample.value > 0 }
                        .map { sample -> sample.value.toDouble() }

                    if (validValuesInSlice.isNotEmpty()) {
                        val averageHrv = validValuesInSlice.average()
                        LOG.info("Calculated average HRV of $averageHrv from ${validValuesInSlice.size} value samples for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
                        if (averageHrv > 0) {
                            recordsToInsert.add(
                                HeartRateVariabilityRmssdRecord(
                                    time = sliceStartBoundary, // Use slice start for averaged value
                                    zoneOffset = offset,
                                    heartRateVariabilityMillis = averageHrv,
                                    metadata = metadata
                                )
                            )
                        } else {
                             LOG.info("Average HRV from value samples is not positive ($averageHrv) for device '$deviceName', not creating record.")
                        }
                    } else {
                        LOG.info("No valid HRV value samples (value > 0 and within slice) found to average for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
                    }
                } else {
                    LOG.info("No HRV value samples found by provider for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
                }
            } else {
                LOG.info("HRV Value Provider not available for device '$deviceName'.")
            }
        }

        if (recordsToInsert.isEmpty()) {
            LOG.info("No HRV records (neither summary nor averaged values) to insert for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
            return true
        }

        LOG.info("Attempting to insert ${recordsToInsert.size} HeartRateVariabilityRmssdRecord(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        if (!HealthConnectUtils.insertRecords(recordsToInsert, healthConnectClient)) {
            LOG.warn("Failed to insert HeartRateVariabilityRmssdRecord chunk for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary. Marking slice as failed.")
            return false
        }

        LOG.info("Successfully inserted HeartRateVariabilityRmssdRecord(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        return true
    }
}