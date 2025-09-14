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
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Percentage
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.entities.AbstractSpo2Sample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset

private val LOG = LoggerFactory.getLogger("Spo2Syncer")

internal object Spo2Syncer : HealthConnectSyncer {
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
        val deviceName = gbDevice.name // For logging consistency

        // 1. Permission Check
        if (HealthPermission.getWritePermission(OxygenSaturationRecord::class) !in grantedPermissions) {
            LOG.info("Skipping SpO2 sync for device '$deviceName'; OxygenSaturationRecord permission not granted.")
            return true // Skipped, not an error
        }

        // 2. Get Samples for the Slice (Provider Check is now inside)
        val samples: List<AbstractSpo2Sample> = try {
            GBApplication.acquireDB().use { dbInstance ->
                val provider = gbDevice.deviceCoordinator.getSpo2SampleProvider(gbDevice, dbInstance.daoSession)
                if (provider == null) {
                    LOG.warn("Spo2SampleProvider not found for device '$deviceName'. Skipping SpO2 sync for slice $sliceStartBoundary to $sliceEndBoundary.")
                    return@use emptyList<AbstractSpo2Sample>()
                }
                @Suppress("UNCHECKED_CAST")
                provider.getAllSamples(sliceStartBoundary.toEpochMilli(), sliceEndBoundary.toEpochMilli()) as List<AbstractSpo2Sample>
            }
        } catch (e: Exception) {
            LOG.error("Error fetching SpO2 samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.", e)
            return false // Data fetching error is a sync failure
        }

        LOG.info("Found ${samples.size} SpO2 samples for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")

        // 3. No Relevant Input Data (Adjusted from original step 4)
        if (samples.isEmpty()) {
            LOG.info("No SpO2 samples to process for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
            return true // No data to process
        }

        val recordsToInsert = mutableListOf<Record>()
        for (sample in samples) {
            val timestamp = Instant.ofEpochMilli(sample.timestamp)
            val spo2Value = sample.spo2
            val spo2AsDouble = spo2Value.toDouble()

            // 4. Data Processing & Filtering (Adjusted from original step 5)
            if (!timestamp.isBefore(sliceStartBoundary) && timestamp.isBefore(sliceEndBoundary)) {
                if (spo2AsDouble > 0 && spo2AsDouble <= 100) {
                    recordsToInsert.add(
                        OxygenSaturationRecord(
                            time = timestamp,
                            zoneOffset = offset,
                            percentage = Percentage(spo2AsDouble),
                            metadata = metadata
                        )
                    )
                } else {
                    LOG.debug("Skipping SpO2 sample for device '$deviceName' at $timestamp with invalid value ($spo2AsDouble). Valid range: >0 and <=100.")
                }
            } else {
                LOG.debug("Skipping SpO2 sample for device '$deviceName' at $timestamp (value: $spo2AsDouble) as it's outside the slice $sliceStartBoundary - $sliceEndBoundary.")
            }
        }

        // 5. No Valid Records to Insert (Adjusted from original step 6)
        if (recordsToInsert.isEmpty()) {
            LOG.info("No valid SpO2 records to insert for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary after filtering.")
            return true
        }

        // 6. Insertion (Adjusted from original step 7)
        LOG.info("Attempting to insert ${recordsToInsert.size} OxygenSaturationRecord(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        if (!HealthConnectUtils.insertRecords(recordsToInsert, healthConnectClient)) {
            LOG.warn("Failed to insert OxygenSaturationRecord chunk into Health Connect for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary. Marking slice as failed.")
            return false // Insertion failed
        }

        LOG.info("Successfully inserted OxygenSaturationRecord(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        return true
    }
}