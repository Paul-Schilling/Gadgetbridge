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
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset

private val LOG = LoggerFactory.getLogger("ActivitySync")

internal suspend fun syncSteps( // Renamed function
    offset: ZoneOffset,
    deviceSamples: List<ActivitySample>,
    healthConnectClient: HealthConnectClient,
    metadata: Metadata,
    sliceStart: Instant,
    grantedPermissions: Set<String>
) {
    // Steps Record Syncing
    if (HealthPermission.getWritePermission(StepsRecord::class) in grantedPermissions) {
        val cleanedStepSamples = deviceSamples.filter { it.steps > 0 }
        LOG.info("Processing ${cleanedStepSamples.size} samples for steps")
        if (cleanedStepSamples.isNotEmpty()) {
            LOG.debug("First step sample: {}", cleanedStepSamples.first())
            LOG.debug("Last step sample: {}", cleanedStepSamples.last())
        }

        val stepsRecordList = mutableListOf<Record>()
        cleanedStepSamples.windowed(2).forEach { (lastSample, sample) ->
            val startTs = Instant.ofEpochSecond(lastSample.timestamp.toLong())
            val endTs = Instant.ofEpochSecond(sample.timestamp.toLong())
            val stepDelta = (sample.steps - lastSample.steps).toLong()
            if (endTs.isAfter(startTs) && stepDelta > 0 && endTs.isAfter(sliceStart)) {
                stepsRecordList.add(StepsRecord(startTs, offset, endTs, offset, stepDelta, metadata))
            }
        }

        stepsRecordList.chunked(HealthConnectUtils.CHUNK_SIZE).forEach {
            HealthConnectUtils.insertRecords(it, healthConnectClient)
        }
    } else {
        LOG.info("Skipping StepsRecord sync; specific permission not granted.")
    }
}
