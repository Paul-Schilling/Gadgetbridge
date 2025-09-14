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
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import nodomain.freeyourgadget.gadgetbridge.devices.SampleProvider // Added for explicit provider typing
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import android.content.Context

private val LOG = LoggerFactory.getLogger("WeightSyncer")

internal object WeightSyncer : HealthConnectSyncer {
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
        require(db != null) { "DBHandler must be provided for WeightSyncer." }
        // deviceSamples and context are not used.

        val deviceName = gbDevice.name

        if (HealthPermission.getWritePermission(WeightRecord::class) !in grantedPermissions) {
            LOG.info("Skipping Weight sync for device '$deviceName'; WeightRecord permission not granted.")
            return true
        }

        @Suppress("UNCHECKED_CAST")
        val provider = gbDevice.deviceCoordinator.getWeightSampleProvider(gbDevice, db.daoSession)
            as? SampleProvider<WeightSample> // Explicitly type the provider

        if (provider == null) {
            LOG.warn("WeightSampleProvider not found for device '$deviceName'. Skipping Weight sync for slice $sliceStartBoundary to $sliceEndBoundary.")
            return true
        }

        val samples: List<WeightSample> // Explicitly type the list
        try {
            // Corrected call
            samples = provider.getAllActivitySamples(sliceStartBoundary.epochSecond.toInt(), sliceEndBoundary.epochSecond.toInt()) as List<WeightSample>
        } catch (e: Exception) {
            LOG.error("Error fetching Weight samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.", e)
            return false
        }

        LOG.info("Found ${samples.size} Weight samples for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")

        if (samples.isEmpty()) {
            LOG.info("No Weight samples to process for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary.")
            return true
        }

        val recordsToInsert = mutableListOf<Record>()
        for (sample in samples) {
            val timestampValue = sample.timestamp // Direct access
            // Corrected property access
            val weightInKgValue = sample.getWeightKg()

            val timestamp = Instant.ofEpochMilli(timestampValue)

            if (weightInKgValue > 0) {
                if (!timestamp.isBefore(sliceStartBoundary) && timestamp.isBefore(sliceEndBoundary)) {
                    recordsToInsert.add(
                        WeightRecord(
                            time = timestamp,
                            zoneOffset = offset,
                            weight = Mass.kilograms(weightInKgValue.toDouble()), // Ensure it's Double
                            metadata = metadata
                        )
                    )
                } else {
                    LOG.debug("Skipping Weight sample for device '$deviceName' at $timestamp (weight: ${weightInKgValue}kg) as it's outside the slice $sliceStartBoundary - $sliceEndBoundary.")
                }
            } else {
                LOG.debug("Skipping Weight sample for device '$deviceName' at $timestamp due to invalid weight: ${weightInKgValue}kg (must be > 0)." )
            }
        }

        if (recordsToInsert.isEmpty()) {
            LOG.info("No valid Weight records to insert for device '$deviceName' in slice $sliceStartBoundary to $sliceEndBoundary after filtering.")
            return true
        }

        LOG.info("Attempting to insert ${recordsToInsert.size} WeightRecord(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        if (!HealthConnectUtils.insertRecords(recordsToInsert, healthConnectClient)) {
            LOG.warn("Failed to insert WeightRecord chunk into Health Connect for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary. Marking slice as failed.")
            return false
        }

        LOG.info("Successfully inserted WeightRecord(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        return true
    }
}