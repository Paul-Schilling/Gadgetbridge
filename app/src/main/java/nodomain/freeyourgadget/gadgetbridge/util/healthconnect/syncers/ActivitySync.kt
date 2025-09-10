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
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime

internal suspend fun syncStepsAndHeartRate(
    offset: ZoneOffset,
    deviceSamples: List<ActivitySample>,
    healthConnectClient: HealthConnectClient,
    metadata: Metadata,
    sliceStart: Instant
) {
    val cleanedStepSamples = deviceSamples.filter { it.steps > 0 }
    LoggerFactory.getLogger(HealthConnectUtils::class.java).info("Processing ${cleanedStepSamples.size} samples for steps")
    if (cleanedStepSamples.isNotEmpty()) {
        LoggerFactory.getLogger(HealthConnectUtils::class.java).debug("First step sample: ${cleanedStepSamples.first()}")
        LoggerFactory.getLogger(HealthConnectUtils::class.java).debug("Last step sample: ${cleanedStepSamples.last()}")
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

    val cleanedHeartrateSamples = deviceSamples.filter { it.heartRate > 0 && it.heartRate < 255 }
    LoggerFactory.getLogger(HealthConnectUtils::class.java).info("Processing ${cleanedHeartrateSamples.size} samples for heart rate")
    if (cleanedHeartrateSamples.isNotEmpty()) {
        LoggerFactory.getLogger(HealthConnectUtils::class.java).debug("First heart rate sample: ${cleanedHeartrateSamples.first()}")
        LoggerFactory.getLogger(HealthConnectUtils::class.java).debug("Last heart rate sample: ${cleanedHeartrateSamples.last()}")
    }

    if (cleanedHeartrateSamples.isEmpty()) return

    val heartRateRecordList = mutableListOf<Record>()
    var currentSamples = mutableListOf<HeartRateRecord.Sample>()
    var previousSample: ActivitySample? = null

    for (currentSample in cleanedHeartrateSamples) {
        previousSample?.let {
            val prevTimestamp = Instant.ofEpochSecond(it.timestamp.toLong())
            val currentTimestamp = Instant.ofEpochSecond(currentSample.timestamp.toLong())

            val newDay = ZonedDateTime.ofInstant(prevTimestamp, offset).toLocalDate() != ZonedDateTime.ofInstant(currentTimestamp, offset).toLocalDate()
            val gapTooLong = currentTimestamp.epochSecond - prevTimestamp.epochSecond > 15 * 60

            if (newDay || gapTooLong || currentSamples.size >= 1000) {
                if (currentSamples.isNotEmpty()) {
                    val recordStartTime = currentSamples.first().time
                    val recordEndTime = currentSamples.last().time
                    if (recordEndTime.isAfter(recordStartTime) && recordEndTime.isAfter(sliceStart)) {
                        heartRateRecordList.add(HeartRateRecord(recordStartTime, offset, recordEndTime, offset, ArrayList(currentSamples), metadata))
                    }
                }
                currentSamples.clear()
            }
        }
        currentSamples.add(HeartRateRecord.Sample(Instant.ofEpochSecond(currentSample.timestamp.toLong()), currentSample.heartRate.toLong()))
        previousSample = currentSample
    }

    if (currentSamples.isNotEmpty()) {
        val recordStartTime = currentSamples.first().time
        val recordEndTime = currentSamples.last().time
        if (recordEndTime.isAfter(recordStartTime) && recordEndTime.isAfter(sliceStart)) {
            heartRateRecordList.add(HeartRateRecord(recordStartTime, offset, recordEndTime, offset, currentSamples, metadata))
        }
    }

    heartRateRecordList.chunked(HealthConnectUtils.CHUNK_SIZE).forEach {
        HealthConnectUtils.insertRecords(it, healthConnectClient)
    }
}
