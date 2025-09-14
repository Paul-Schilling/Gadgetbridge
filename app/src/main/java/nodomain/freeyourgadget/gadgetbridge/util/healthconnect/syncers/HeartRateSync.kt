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
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.HeartRateUtils
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.Prefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import android.content.Context

private val LOG = LoggerFactory.getLogger("HeartRateSyncer")

internal object HeartRateSyncer : HealthConnectSyncer {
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
        require(deviceSamples != null) { "deviceSamples must be provided for HeartRateSyncer." }
        // db and context are not used by this syncer.

        val deviceName = gbDevice.name // Use Gadgetbridge device name for logging

        // 1. Permission Check
        if (HealthPermission.getWritePermission(HeartRateRecord::class) !in grantedPermissions) {
            LOG.info("Skipping Heart Rate sync for device '$deviceName'; HeartRateRecord permission not granted.")
            return true
        }

        // 2. Relevant Input Data Check
        val prefs: Prefs = GBApplication.getPrefs()
        val maxHeartRateValue = prefs.getInt(GBPrefs.CHART_MAX_HEART_RATE, HeartRateUtils.MAX_HEART_RATE_VALUE)
        val minHeartRateValue = prefs.getInt(GBPrefs.CHART_MIN_HEART_RATE, HeartRateUtils.MIN_HEART_RATE_VALUE)

        val validHRSamples = deviceSamples
            .filter { it.heartRate >= minHeartRateValue && it.heartRate <= maxHeartRateValue }
            .sortedBy { it.timestamp }

        if (validHRSamples.isEmpty()) {
            LOG.info("No valid heart rate samples found for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
            return true
        }

        LOG.info("Processing ${validHRSamples.size} valid heart rate samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")

        val heartRateRecordList = mutableListOf<Record>()
        val currentHcSamples = mutableListOf<HeartRateRecord.Sample>()
        var previousSampleTimestamp: Instant? = null

        for (gbSample in validHRSamples) {
            val currentSampleTimestamp = Instant.ofEpochSecond(gbSample.timestamp.toLong())

            // Ensure sample is strictly within the slice [sliceStartBoundary, sliceEndBoundary)
            if (currentSampleTimestamp.isBefore(sliceStartBoundary) || !currentSampleTimestamp.isBefore(sliceEndBoundary)) {
                // LOG.trace("HR sample for device '$deviceName' at $currentSampleTimestamp is outside slice $sliceStartBoundary - $sliceEndBoundary. Skipping.")
                continue
            }

            previousSampleTimestamp?.let { prevTs ->
                val newDay = ZonedDateTime.ofInstant(prevTs, offset).toLocalDate() != ZonedDateTime.ofInstant(currentSampleTimestamp, offset).toLocalDate()
                val gapTooLong = currentSampleTimestamp.epochSecond - prevTs.epochSecond > 15 * 60 // 15 min gap
                val samplesFull = currentHcSamples.size >= HealthConnectUtils.MAX_SAMPLES_PER_HEART_RATE_RECORD // Use a defined constant

                if (newDay || gapTooLong || samplesFull) {
                    if (currentHcSamples.isNotEmpty()) {
                        val recordStartTime = currentHcSamples.first().time
                        var recordEndTime = currentHcSamples.last().time
                        
                        if (recordEndTime == recordStartTime) { // Ensure duration is positive for HC
                            recordEndTime = recordEndTime.plusMillis(1)
                        }

                        if (recordEndTime.isAfter(recordStartTime)) { // Should always be true after adjustment if currentHcSamples is not empty
                            LOG.debug("Creating HeartRateRecord for device '$deviceName' from $recordStartTime to $recordEndTime with ${currentHcSamples.size} samples.")
                            heartRateRecordList.add(HeartRateRecord(recordStartTime, offset, recordEndTime, offset, ArrayList(currentHcSamples), metadata))
                        } else {
                             LOG.warn("Skipping HeartRateRecord for device '$deviceName' from $recordStartTime to $recordEndTime due to invalid duration even after adjustment.")
                        }
                    }
                    currentHcSamples.clear()
                }
            }
            currentHcSamples.add(HeartRateRecord.Sample(currentSampleTimestamp, gbSample.heartRate.toLong()))
            previousSampleTimestamp = currentSampleTimestamp
        }

        if (currentHcSamples.isNotEmpty()) {
            val recordStartTime = currentHcSamples.first().time
            var recordEndTime = currentHcSamples.last().time
            if (recordEndTime == recordStartTime) { // Ensure duration is positive for HC
                recordEndTime = recordEndTime.plusMillis(1)
            }

            if (recordEndTime.isAfter(recordStartTime)) {
                LOG.debug("Creating final HeartRateRecord for device '$deviceName' from $recordStartTime to $recordEndTime with ${currentHcSamples.size} samples.")
                heartRateRecordList.add(HeartRateRecord(recordStartTime, offset, recordEndTime, offset, ArrayList(currentHcSamples), metadata))
            } else {
                LOG.warn("Skipping final HeartRateRecord for device '$deviceName' from $recordStartTime to $recordEndTime due to invalid duration even after adjustment.")
            }
        }

        if (heartRateRecordList.isEmpty()) {
            LOG.info("No valid HeartRateRecord(s) created for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary after processing ${validHRSamples.size} samples.")
            return true
        }

        LOG.info("Attempting to insert ${heartRateRecordList.size} HeartRateRecord(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        for (chunk in heartRateRecordList.chunked(HealthConnectUtils.CHUNK_SIZE)) {
            if (!HealthConnectUtils.insertRecords(chunk, healthConnectClient)) {
                LOG.warn("Failed to insert a chunk of HeartRateRecord into Health Connect for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary. Marking slice as failed.")
                return false
            }
        }

        LOG.info("Successfully inserted HeartRateRecord(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        return true
    }
}