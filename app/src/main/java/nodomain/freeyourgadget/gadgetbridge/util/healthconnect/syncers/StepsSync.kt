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
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import android.content.Context

private val LOG = LoggerFactory.getLogger("StepsSyncer")

internal object StepsSyncer : HealthConnectSyncer {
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
        require(deviceSamples != null) { "deviceSamples must be provided for StepsSyncer." }
        // db and context are not used by this syncer.

        val deviceName = gbDevice.name // Use Gadgetbridge device name

        // 1. Permission Check
        if (HealthPermission.getWritePermission(StepsRecord::class) !in grantedPermissions) {
            LOG.info("Skipping Steps sync for device '$deviceName'; StepsRecord permission not granted.")
            return true
        }

        // 2. Relevant Input Data Check
        val relevantSamples = deviceSamples.filter { it.steps > 0 }.sortedBy { it.timestamp }

        if (relevantSamples.size < 2) {
            LOG.info("Not enough relevant step samples (<2) for device '$deviceName' in the provided deviceSamples for slice $sliceStartBoundary to $sliceEndBoundary. Count: ${relevantSamples.size}")
            return true
        }

        LOG.info("Processing ${relevantSamples.size} samples for steps for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")

        val stepsRecordList = mutableListOf<Record>()
        relevantSamples.windowed(2).forEach { (lastSample, currentSample) ->
            val startTs = Instant.ofEpochSecond(lastSample.timestamp.toLong())
            val endTs = Instant.ofEpochSecond(currentSample.timestamp.toLong())

            if (endTs.isAfter(startTs)) {
                val stepDelta = (currentSample.steps - lastSample.steps).toLong()
                if (stepDelta > 0) {
                    // Ensure the record's interval [startTs, endTs) overlaps with the slice [sliceStartBoundary, sliceEndBoundary)
                    if (endTs.isAfter(sliceStartBoundary) && startTs.isBefore(sliceEndBoundary)) {
                        stepsRecordList.add(StepsRecord(startTs, offset, endTs, offset, stepDelta, metadata))
                    } else {
                        LOG.debug("Skipping step delta for device '$deviceName' from $startTs to $endTs as its interval is outside the slice $sliceStartBoundary - $sliceEndBoundary.")
                    }
                } else if (stepDelta < 0) {
                    LOG.warn("Negative step delta encountered for device '$deviceName' between $startTs and $endTs. Steps went from ${lastSample.steps} to ${currentSample.steps}. Skipping this delta.")
                }
            }
        }

        // 3. No Valid Records to Insert
        if (stepsRecordList.isEmpty()) {
            LOG.info("No valid StepsRecord created for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary after processing ${relevantSamples.size} samples.")
            return true
        }

        // 4. Insertion (with chunking)
        LOG.info("Attempting to insert ${stepsRecordList.size} StepsRecord(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        for (chunk in stepsRecordList.chunked(HealthConnectUtils.CHUNK_SIZE)) {
            if (!HealthConnectUtils.insertRecords(chunk, healthConnectClient)) {
                LOG.warn("Failed to insert a chunk of StepsRecord into Health Connect for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary. Marking slice as failed.")
                return false
            }
        }

        LOG.info("Successfully inserted StepsRecord(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        return true
    }
}