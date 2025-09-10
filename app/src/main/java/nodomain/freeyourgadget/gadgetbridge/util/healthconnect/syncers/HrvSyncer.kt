/*  Copyright (C) 2023-2024 Gideon Zenz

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
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset

internal suspend fun syncHrv(
    offset: ZoneOffset,
    db: DBHandler,
    gbDevice: GBDevice,
    healthConnectClient: HealthConnectClient,
    metadata: Metadata,
    sliceStart: Instant,
    sliceEnd: Instant
) {
    val coordinator = gbDevice.deviceCoordinator
    val summaryProvider = coordinator.getHrvSummarySampleProvider(gbDevice, db.daoSession)
    val records = mutableListOf<Record>()

    if (summaryProvider != null) {
        val summarySamples = summaryProvider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli())
        if (summarySamples.isNotEmpty()) {
            LoggerFactory.getLogger(HealthConnectUtils::class.java).info("Found ${summarySamples.size} hrv summary samples")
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

    if (records.isEmpty()) {
        val valueProvider = coordinator.getHrvValueSampleProvider(gbDevice, db.daoSession)
        if (valueProvider != null) {
            val valueSamples = valueProvider.getAllSamples(sliceStart.toEpochMilli(), sliceEnd.toEpochMilli())
            if (valueSamples.isNotEmpty()) {
                LoggerFactory.getLogger(HealthConnectUtils::class.java).info("Found ${valueSamples.size} hrv value samples")
                val averageHrv = valueSamples.map { it.value }.average()
                if (averageHrv > 0) {
                    val firstSampleTime = Instant.ofEpochMilli(valueSamples.first().timestamp)
                    records.add(
                        HeartRateVariabilityRmssdRecord(
                            time = firstSampleTime,
                            zoneOffset = offset,
                            heartRateVariabilityMillis = averageHrv,
                            metadata = metadata
                        )
                    )
                }
            }
        }
    }
    HealthConnectUtils.insertRecords(records, healthConnectClient)
}
