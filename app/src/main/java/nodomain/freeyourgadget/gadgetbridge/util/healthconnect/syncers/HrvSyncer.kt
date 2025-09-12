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
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset

private val LOG = LoggerFactory.getLogger("HrvSyncer") // Changed logger

internal suspend fun syncHrv(
    offset: ZoneOffset,
    db: DBHandler,
    gbDevice: GBDevice,
    healthConnectClient: HealthConnectClient,
    metadata: Metadata,
    sliceStart: Instant,
    sliceEnd: Instant,
    grantedPermissions: Set<String> // Added parameter
) {
    if (HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class) !in grantedPermissions) {
        LOG.info("Skipping HRV sync; HeartRateVariabilityRmssdRecord permission not granted.")
        return
    }

    val coordinator = gbDevice.deviceCoordinator
    val summaryProvider = coordinator.getHrvSummarySampleProvider(gbDevice, db.daoSession)
    val records = mutableListOf<Record>()

    if (summaryProvider == null) {
        // If no summary provider, attempt with value provider directly as fallback for records list population
        LOG.info("HRV Summary Provider not available, attempting with HRV Value Provider.")
    } else {
        val summarySamples = summaryProvider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli())
        if (summarySamples.isNotEmpty()) {
            LOG.info("Found ${summarySamples.size} hrv summary samples")
            for (sample in summarySamples) {
                if (sample.lastNightAverage > 0) {
                    val timestamp = Instant.ofEpochMilli(sample.timestamp)
                    records.add(
                        HeartRateVariabilityRmssdRecord(
                            time = timestamp,
                            zoneOffset = offset,
                            heartRateVariabilityMillis = sample.lastNightAverage.toDouble(),
                            metadata = metadata
                        )
                    )
                }
            }
        }
    }

    // If no records from summary provider, try value provider
    if (records.isEmpty()) {
        val valueProvider = coordinator.getHrvValueSampleProvider(gbDevice, db.daoSession)
        if (valueProvider != null) {
            val valueSamples = valueProvider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli())
            if (valueSamples.isNotEmpty()) {
                LOG.info("Found ${valueSamples.size} hrv value samples (used as fallback or primary)")
                val averageHrv = valueSamples.map { it.value }.average()
                if (averageHrv > 0) {
                    // Use the timestamp of the first sample in the slice for the aggregated record
                    val firstSampleTimeInSlice = valueSamples.first().timestamp.let { Instant.ofEpochMilli(it) }
                    records.add(
                        HeartRateVariabilityRmssdRecord(
                            time = firstSampleTimeInSlice, // Using first sample's time as representative for the averaged period
                            zoneOffset = offset,
                            heartRateVariabilityMillis = averageHrv,
                            metadata = metadata
                        )
                    )
                }
            }
        } else {
            LOG.info("No HRV Value Provider available or no value samples found.")
        }
    }

    if (records.isNotEmpty()) {
        HealthConnectUtils.insertRecords(records, healthConnectClient)
    }
}
