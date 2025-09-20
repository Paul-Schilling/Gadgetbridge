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
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import nodomain.freeyourgadget.gadgetbridge.activities.charts.SleepAnalysis
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectUtils
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneOffset

private val LOG = LoggerFactory.getLogger("SleepSyncer")

internal object SleepSyncer : HealthConnectSyncer {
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
        require(deviceSamples != null) { "deviceSamples must be provided for SleepSyncer." }

        val deviceName = gbDevice.aliasOrName

        if (HealthPermission.getWritePermission(SleepSessionRecord::class) !in grantedPermissions) {
            LOG.info("Skipping Sleep sync for device '$deviceName'; SleepSessionRecord permission not granted.")
            return true
        }

        if (deviceSamples.isEmpty()) {
            LOG.info("No device samples provided for sleep analysis for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
            return true
        }

        val sortedDeviceSamples = deviceSamples.sortedBy { it.timestamp }

        val sleepAnalysis = SleepAnalysis()
        val allIdentifiedSessions = sleepAnalysis.calculateSleepSessions(sortedDeviceSamples)

        if (allIdentifiedSessions.isEmpty()) {
            LOG.info("No sleep sessions identified by SleepAnalysis for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
            return true
        }

        LOG.info("SleepAnalysis identified ${allIdentifiedSessions.size} sleep sessions for device '$deviceName'. Filtering by slice: $sliceStartBoundary to $sliceEndBoundary.")

        var anySessionInsertionFailed = false
        var sessionsProcessedInThisSlice = 0

        for (analysisSession in allIdentifiedSessions) {
            // Get session boundaries from SleepAnalysis (timestamps of first and last sample in the session)
            val sessionBoundaryStart = analysisSession.sleepStart.toInstant()
            val sessionBoundaryEndInclusive = analysisSession.sleepEnd.toInstant() // Timestamp of the last sample

            // Perform a preliminary overlap check with the current slice
            if (sessionBoundaryStart.isBefore(sliceEndBoundary) && sessionBoundaryEndInclusive.isAfter(sliceStartBoundary)) {

                // Filter the original (sorted) device samples that fall within this specific session's timeframe
                val samplesForThisSession = sortedDeviceSamples.filter {
                    val sampleEpochSeconds = it.timestamp.toLong()
                    sampleEpochSeconds >= (analysisSession.sleepStart.time / 1000L) &&
                            sampleEpochSeconds <= (analysisSession.sleepEnd.time / 1000L)
                }

                if (samplesForThisSession.isEmpty()) {
                    LOG.debug("Skipping session from SleepAnalysis for device '$deviceName' as no samples were found in the original list for its timeframe ($sessionBoundaryStart to $sessionBoundaryEndInclusive).")
                    continue
                }

                val nominalSessionStart = samplesForThisSession.first().timestamp.toLong().let { Instant.ofEpochSecond(it) }
                val nominalSessionEnd = samplesForThisSession.last().timestamp.toLong().let { Instant.ofEpochSecond(it) }

                LOG.info("Processing sleep session (identified by SleepAnalysis) for device '$deviceName' (Nominal sample range: $nominalSessionStart to $nominalSessionEnd) as it overlaps with slice $sliceStartBoundary to $sliceEndBoundary.")
                sessionsProcessedInThisSlice++

                val stages = mutableListOf<SleepSessionRecord.Stage>()
                if (samplesForThisSession.isNotEmpty()) {
                    var currentIndex = 0
                    while (currentIndex < samplesForThisSession.size) {
                        val firstSampleOfStage = samplesForThisSession[currentIndex]
                        val stageType = mapActivityKindToSleepStage(firstSampleOfStage.kind)

                        if (stageType == SleepSessionRecord.STAGE_TYPE_UNKNOWN) {
                            currentIndex++
                            continue
                        }

                        val stageStartTime = Instant.ofEpochSecond(firstSampleOfStage.timestamp.toLong())
                        var nextDifferentSampleIndex = currentIndex + 1
                        while (nextDifferentSampleIndex < samplesForThisSession.size &&
                            mapActivityKindToSleepStage(samplesForThisSession[nextDifferentSampleIndex].kind) == stageType) {
                            nextDifferentSampleIndex++
                        }

                        val stageEndTime: Instant
                        if (nextDifferentSampleIndex < samplesForThisSession.size) {
                            // Stage ends when the next, different sample begins
                            stageEndTime = Instant.ofEpochSecond(samplesForThisSession[nextDifferentSampleIndex].timestamp.toLong())
                        } else {
                            // This is the last stage of this session. End time is slightly after the last sample's timestamp.
                            val lastSampleTimestamp = samplesForThisSession.last().timestamp.toLong()
                            val provisionalEnd = Instant.ofEpochSecond(lastSampleTimestamp)
                            // Ensure endTime is exclusive and after startTime
                            stageEndTime = if (provisionalEnd.plusMillis(1).isAfter(stageStartTime)) {
                                provisionalEnd.plusMillis(1)
                            } else {
                                stageStartTime.plusSeconds(1) // Fallback for very short/single sample stages
                            }
                        }

                        if (stageEndTime.isAfter(stageStartTime)) {
                            stages.add(SleepSessionRecord.Stage(stageStartTime, stageEndTime, stageType))
                        } else {
                            LOG.trace("Skipping zero or negative duration stage for device '$deviceName' at $stageStartTime (type $stageType), proposed end $stageEndTime.")
                        }
                        currentIndex = nextDifferentSampleIndex
                    }
                }

                if (stages.isEmpty()) {
                    LOG.warn("No valid sleep stages derived for session (Nominal range: $nominalSessionStart to $nominalSessionEnd, identified by SleepAnalysis) for device '$deviceName'. Skipping this session.")
                    continue
                }

                val recordFinalStartTime = stages.first().startTime
                val recordFinalEndTime = stages.last().endTime // This is the exclusive end of the last stage

                if (!recordFinalEndTime.isAfter(recordFinalStartTime)) {
                    LOG.warn("Skipping sleep session for device '$deviceName' due to invalid overall stage timings after processing (End: $recordFinalEndTime, Start: $recordFinalStartTime). Stages: ${stages.size}")
                    continue
                }

                val sessionRecord = SleepSessionRecord(
                    startTime = recordFinalStartTime,
                    startZoneOffset = offset,
                    endTime = recordFinalEndTime,
                    endZoneOffset = offset,
                    title = "Sleep Session from $deviceName",
                    notes = "Sleep data from Gadgetbridge device: $deviceName.",
                    stages = stages,
                    metadata = metadata
                )

                if (!HealthConnectUtils.insertRecords(listOf(sessionRecord), healthConnectClient)) {
                    LOG.warn("Failed to insert SleepSessionRecord for device '$deviceName' (Session: $recordFinalStartTime to $recordFinalEndTime). Marking slice as failed for sleep.")
                    anySessionInsertionFailed = true
                    break // Stop processing this slice if one insertion fails
                } else {
                    LOG.info("Successfully inserted SleepSessionRecord for device '$deviceName' (Session: $recordFinalStartTime to $recordFinalEndTime). Stages: ${stages.size}")
                }
            } else {
                LOG.debug("Skipping sleep session (identified by SleepAnalysis) for device '$deviceName' (Timeframe: $sessionBoundaryStart to $sessionBoundaryEndInclusive) as it does not overlap with current slice ($sliceStartBoundary to $sliceEndBoundary).")
            }
        }

        if (anySessionInsertionFailed) {
            return false
        }

        if (sessionsProcessedInThisSlice == 0 && allIdentifiedSessions.isNotEmpty()) {
            LOG.info("No sleep sessions were processed for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary (e.g., all outside this slice, no valid stages, or no samples within analysis bounds).")
        } else if (sessionsProcessedInThisSlice > 0) {
            LOG.info("Finished processing $sessionsProcessedInThisSlice sleep session(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        }

        return true
    }

    private fun isSleepActivityKind(kind: ActivityKind): Boolean { // This function is not used anymore after refactoring
        return kind == ActivityKind.DEEP_SLEEP ||
                kind == ActivityKind.LIGHT_SLEEP ||
                kind == ActivityKind.REM_SLEEP ||
                kind == ActivityKind.AWAKE_SLEEP
    }

    private fun mapActivityKindToSleepStage(activityKind: ActivityKind): Int {
        return when (activityKind) {
            ActivityKind.DEEP_SLEEP -> SleepSessionRecord.STAGE_TYPE_DEEP
            ActivityKind.LIGHT_SLEEP -> SleepSessionRecord.STAGE_TYPE_LIGHT
            ActivityKind.REM_SLEEP -> SleepSessionRecord.STAGE_TYPE_REM
            ActivityKind.AWAKE_SLEEP -> SleepSessionRecord.STAGE_TYPE_AWAKE
            else -> SleepSessionRecord.STAGE_TYPE_UNKNOWN
        }
    }
}
