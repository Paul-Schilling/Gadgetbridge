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
import androidx.health.connect.client.permission.HealthPermission // Added import
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset

private val LOG = LoggerFactory.getLogger("WeightSyncer") // Changed logger

internal suspend fun syncWeight(
    offset: ZoneOffset,
    db: DBHandler,
    gbDevice: GBDevice,
    healthConnectClient: HealthConnectClient,
    metadata: Metadata,
    sliceStart: Instant,
    sliceEnd: Instant,
    grantedPermissions: Set<String> // Added parameter
) {
    if (HealthPermission.getWritePermission(WeightRecord::class) !in grantedPermissions) {
        LOG.info("Skipping Weight sync; WeightRecord permission not granted.")
        return
    }

    val provider = gbDevice.deviceCoordinator.getWeightSampleProvider(gbDevice, db.daoSession) ?: return
    val samples = provider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli())
    LOG.info("Found ${samples.size} weight samples")
    val records = mutableListOf<Record>()
    for (sample in samples) {
        val timestamp = Instant.ofEpochMilli(sample.timestamp)
        records.add(
            WeightRecord(
                time = timestamp,
                zoneOffset = offset,
                weight = Mass.kilograms(sample.weightKg.toDouble()),
                metadata = metadata
            )
        )
    }
    if (records.isNotEmpty()) {
        HealthConnectUtils.insertRecords(records, healthConnectClient)
    }
}
