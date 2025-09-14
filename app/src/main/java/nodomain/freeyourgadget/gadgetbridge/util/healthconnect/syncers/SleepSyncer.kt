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
import nodomain.freeyourgadget.gadgetbridge.activities.charts.SleepAnalysis // Used for constants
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

        val deviceName = gbDevice.name // Use Gadgetbridge device name for logging

        if (HealthPermission.getWritePermission(SleepSessionRecord::class) !in grantedPermissions) {
            LOG.info("Skipping Sleep sync for device '$deviceName'; SleepSessionRecord permission not granted.")
            return true
        }

        if (deviceSamples.isEmpty()) {
            LOG.info("No device samples provided for sleep analysis for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
            return true
        }

        val potentialSleepSessions = mutableListOf<List<ActivitySample>>()
        val currentSessionSamples = mutableListOf<ActivitySample>()

        deviceSamples.sortedBy { it.timestamp }.forEach { sample ->
            if (isSleepActivityKind(sample.kind)) {
                if (currentSessionSamples.isNotEmpty()) {
                    val timeDiffSeconds = sample.timestamp - currentSessionSamples.last().timestamp
                    if (timeDiffSeconds > SleepAnalysis.MAX_WAKE_PHASE_LENGTH) {
                        if (currentSessionSamples.last().timestamp - currentSessionSamples.first().timestamp >= SleepAnalysis.MIN_SESSION_LENGTH) {
                            potentialSleepSessions.add(ArrayList(currentSessionSamples))
                        }
                        currentSessionSamples.clear()
                    }
                }
                currentSessionSamples.add(sample)
            } else {
                if (currentSessionSamples.isNotEmpty() && currentSessionSamples.last().timestamp - currentSessionSamples.first().timestamp >= SleepAnalysis.MIN_SESSION_LENGTH) {
                    potentialSleepSessions.add(ArrayList(currentSessionSamples))
                }
                currentSessionSamples.clear()
            }
        }
        if (currentSessionSamples.isNotEmpty() && currentSessionSamples.last().timestamp - currentSessionSamples.first().timestamp >= SleepAnalysis.MIN_SESSION_LENGTH) {
            potentialSleepSessions.add(ArrayList(currentSessionSamples))
        }

        if (potentialSleepSessions.isEmpty()) {
            LOG.info("No potential sleep sessions derived from device samples for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
            return true
        }

        LOG.info("Found ${potentialSleepSessions.size} potential sleep sessions for device '$deviceName'. Filtering by slice: $sliceStartBoundary to $sliceEndBoundary.")

        var anySessionInsertionFailed = false
        var sessionsProcessedInThisSlice = 0

        for (sessionSamplesList in potentialSleepSessions) {
            if (sessionSamplesList.isEmpty()) {
                LOG.debug("Skipping potential sleep session for device '$deviceName' with no samples.")
                continue
            }

            val sessionActualStart = Instant.ofEpochSecond(sessionSamplesList.first().timestamp.toLong())
            val sessionActualEnd = Instant.ofEpochSecond(sessionSamplesList.last().timestamp.toLong())

            if (sessionActualStart.isBefore(sliceEndBoundary) && sessionActualEnd.isAfter(sliceStartBoundary)) {
                if (!sessionActualEnd.isAfter(sessionActualStart) && sessionSamplesList.size > 1) {
                    LOG.warn("Skipping invalid sleep session for device '$deviceName': End time $sessionActualEnd is not after start time $sessionActualStart with ${sessionSamplesList.size} samples.")
                    continue
                }

                sessionsProcessedInThisSlice++
                LOG.info("Processing sleep session for device '$deviceName' (Samples from: $sessionActualStart to $sessionActualEnd) as it overlaps with slice $sliceStartBoundary to $sliceEndBoundary.")

                val hcSessionStartTime = sessionActualStart
                val hcSessionEndTime = if (sessionActualEnd.isAfter(hcSessionStartTime)) {
                    sessionActualEnd.plusMillis(1) // Ensure end is exclusive and after start
                } else {
                    hcSessionStartTime.plusSeconds(1) // For single point or zero duration samples
                }

                val stages = mutableListOf<SleepSessionRecord.Stage>()
                if (sessionSamplesList.isNotEmpty()) {
                    var currentIndex = 0
                    while (currentIndex < sessionSamplesList.size) {
                        val firstSampleOfStage = sessionSamplesList[currentIndex]
                        val stageType = mapActivityKindToSleepStage(firstSampleOfStage.kind)

                        if (stageType == SleepSessionRecord.STAGE_TYPE_UNKNOWN) {
                            currentIndex++ // Move to the next sample
                            continue // Skip unknown stage types
                        }

                        val stageStartTime = Instant.ofEpochSecond(firstSampleOfStage.timestamp.toLong())

                        var nextDifferentSampleIndex = currentIndex + 1
                        while (nextDifferentSampleIndex < sessionSamplesList.size &&
                            mapActivityKindToSleepStage(sessionSamplesList[nextDifferentSampleIndex].kind) == stageType) {
                            nextDifferentSampleIndex++
                        }

                        val stageEndTime: Instant
                        if (nextDifferentSampleIndex < sessionSamplesList.size) {
                            // Stage ends when the next, different sample begins
                            stageEndTime = Instant.ofEpochSecond(sessionSamplesList[nextDifferentSampleIndex].timestamp.toLong())
                        } else {
                            // This is the last group of samples, so the stage extends to the end of the Health Connect session.
                            stageEndTime = hcSessionEndTime
                        }

                        // Add stage only if it has a positive duration
                        if (stageEndTime.isAfter(stageStartTime)) {
                            stages.add(SleepSessionRecord.Stage(stageStartTime, stageEndTime, stageType))
                        } else {
                            LOG.trace("Skipping zero or negative duration stage for device '$deviceName' at $stageStartTime (type $stageType), proposed end $stageEndTime.")
                        }
                        currentIndex = nextDifferentSampleIndex // Move to the start of the next stage group
                    }
                }

                if (stages.isEmpty()) {
                    LOG.warn("No valid sleep stages derived for session (Samples from $sessionActualStart to $sessionActualEnd) for device '$deviceName'. Skipping this session.")
                    continue
                }

                val recordFinalStartTime = stages.first().startTime
                val recordFinalEndTime = stages.last().endTime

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
                    break
                } else {
                    LOG.info("Successfully inserted SleepSessionRecord for device '$deviceName' (Session: $recordFinalStartTime to $recordFinalEndTime). Stages: ${stages.size}")
                }
            } else {
                LOG.debug("Skipping sleep session for device '$deviceName' (Samples from $sessionActualStart to $sessionActualEnd) as it does not overlap with current slice ($sliceStartBoundary to $sliceEndBoundary).")
            }
        }

        if (anySessionInsertionFailed) {
            return false
        }

        if (sessionsProcessedInThisSlice == 0 && potentialSleepSessions.isNotEmpty()) {
            LOG.info("No sleep sessions were processed for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary (e.g., all outside this slice or no valid stages).")
        } else if (sessionsProcessedInThisSlice > 0) {
            LOG.info("Finished processing $sessionsProcessedInThisSlice sleep session(s) for device '$deviceName' for slice $sliceStartBoundary to $sliceEndBoundary.")
        }

        return true
    }

    private fun isSleepActivityKind(kind: ActivityKind): Boolean {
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
