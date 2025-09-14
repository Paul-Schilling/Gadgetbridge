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
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.SampleProvider
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.model.HrvSummarySample
import nodomain.freeyourgadget.gadgetbridge.model.HrvValueSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset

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
        deviceSamples: List<ActivitySample>?,
        context: Context?
    ): Boolean {
        val deviceName = gbDevice.name

        if (HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class) !in grantedPermissions) {
            LOG.info("Skipping HRV sync for device '$deviceName'; HeartRateVariabilityRmssdRecord permission not granted.")
            return true
        }

        val recordsToInsert = mutableListOf<Record>()
        val coordinator = gbDevice.deviceCoordinator
        var summarySamplesProcessed = false

        try {
            GBApplication.acquireDB().use { dbInstance ->
                @Suppress("UNCHECKED_CAST")
                val summaryProvider = coordinator.getHrvSummarySampleProvider(gbDevice, dbInstance.daoSession)
                    as? SampleProvider<HrvSummarySample>

                if (summaryProvider != null) {
                    LOG.info("Attempting HRV sync with Summary Provider for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
                    val summarySamples: List<HrvSummarySample> = try {
                        summaryProvider.getAllActivitySamples(sliceStartBoundary.epochSecond.toInt(), sliceEndBoundary.epochSecond.toInt()) as List<HrvSummarySample>
                    } catch (e: Exception) {
                        LOG.error("Error fetching HRV summary samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.", e)
                        // Not returning false here, will try value provider if summary fails mid-operation
                        emptyList()
                    }

                    if (summarySamples.isNotEmpty()) {
                        summarySamplesProcessed = true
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
            }
        } catch (e: Exception) {
            LOG.error("Error during HRV summary sync for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.", e)
            // If summary processing itself throws an error (outside of sample fetching), we might still try value provider
            // For now, let's assume this error is critical for summary and let it proceed to value provider if recordsToInsert is empty.
        }
        

        if (recordsToInsert.isEmpty() && !summarySamplesProcessed) { // Only try value provider if summary samples were not found or provider was null (or failed to get samples)
            LOG.info("No records from HRV Summary Provider for device '$deviceName'. Attempting with HRV Value Provider.")
            try {
                GBApplication.acquireDB().use { dbInstance ->
                    @Suppress("UNCHECKED_CAST")
                    val valueProvider = coordinator.getHrvValueSampleProvider(gbDevice, dbInstance.daoSession)
                        as? SampleProvider<HrvValueSample>

                    if (valueProvider != null) {
                        val valueSamples: List<HrvValueSample> = try {
                            valueProvider.getAllActivitySamples(sliceStartBoundary.epochSecond.toInt(), sliceEndBoundary.epochSecond.toInt()) as List<HrvValueSample>
                        } catch (e: Exception) {
                            LOG.error("Error fetching HRV value samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.", e)
                            return false // Critical failure if value provider sample fetching fails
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
            } catch (e: Exception) {
                 LOG.error("Error during HRV value sync for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.", e)
                 return false // Critical failure if value provider processing encounters an error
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