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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.content.edit
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.*
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncStateDao
import nodomain.freeyourgadget.gadgetbridge.withDbLock
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.slf4j.LoggerFactory
import nodomain.freeyourgadget.gadgetbridge.R

// This data class is used by handlePermissionsResult, so it's defined here.
data class PermissionsResultOutcome(
    val success: Boolean,
    val healthConnectClient: HealthConnectClient?,
    val message: String?,
    val messageType: Int = GB.INFO,
    val requiresUiRefresh: Boolean = false,
    val startSync: Boolean = false
)

object HealthConnectPermissionManager {

    private val LOG = LoggerFactory.getLogger(HealthConnectPermissionManager::class.java)

    const val PREF_KEY_LAST_GRANTED_HC_PERMISSIONS = "health_connect_last_granted_permissions"

    // This is the set of all permissions Gadgetbridge might request for Health Connect.
    val requiredHealthConnectPermissions: Set<String> = setOf(
        HealthPermission.getWritePermission(StepsRecord::class),
        HealthPermission.getWritePermission(HeartRateRecord::class),
        HealthPermission.getWritePermission(ExerciseSessionRecord::class),
        HealthPermission.getWritePermission(SleepSessionRecord::class),
        HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
        HealthPermission.getWritePermission(DistanceRecord::class),
        HealthPermission.getWritePermission(Vo2MaxRecord::class),
        HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class),
        HealthPermission.getWritePermission(WeightRecord::class),
        HealthPermission.getWritePermission(OxygenSaturationRecord::class),
        HealthPermission.getWritePermission(BodyTemperatureRecord::class),
        HealthPermission.getWritePermission(SkinTemperatureRecord::class)
    )

    // This enum aligns with how data types are stored in HealthConnectSyncStateDao
    enum class HealthConnectDataType {
        ACTIVITY,
        SLEEP,
        VO2MAX,
        HRV,
        WEIGHT,
        SPO2,
        TEMPERATURE
    }

    // Helper to map a specific permission string to our internal HealthConnectDataType.
    // This is used to determine which sync state to clear if a permission is revoked.
    private fun getDataTypeForPermission(permission: String): HealthConnectDataType? {
        return when (permission) {
            HealthPermission.getWritePermission(StepsRecord::class),
            HealthPermission.getWritePermission(HeartRateRecord::class),
            HealthPermission.getWritePermission(ExerciseSessionRecord::class),
            HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
            HealthPermission.getWritePermission(DistanceRecord::class) -> HealthConnectDataType.ACTIVITY

            HealthPermission.getWritePermission(SleepSessionRecord::class) -> HealthConnectDataType.SLEEP
            HealthPermission.getWritePermission(Vo2MaxRecord::class) -> HealthConnectDataType.VO2MAX
            HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class) -> HealthConnectDataType.HRV
            HealthPermission.getWritePermission(WeightRecord::class) -> HealthConnectDataType.WEIGHT
            HealthPermission.getWritePermission(OxygenSaturationRecord::class) -> HealthConnectDataType.SPO2
            HealthPermission.getWritePermission(BodyTemperatureRecord::class),
            HealthPermission.getWritePermission(SkinTemperatureRecord::class) -> HealthConnectDataType.TEMPERATURE
            else -> {
                LOG.warn("Unmapped Health Connect permission for sync state clearing: $permission")
                null
            }
        }
    }

    // Helper to get all required Health Connect API permission strings for a given internal HealthConnectDataType.
    // This is used by the sync implementation to check if it's allowed to sync a certain data type.
    fun getRequiredPermissionsForDataType(dataType: HealthConnectDataType): Set<String> {
        return when (dataType) {
            HealthConnectDataType.ACTIVITY -> setOf(
                HealthPermission.getWritePermission(StepsRecord::class),
                HealthPermission.getWritePermission(HeartRateRecord::class),
                HealthPermission.getWritePermission(ExerciseSessionRecord::class),
                HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
                HealthPermission.getWritePermission(DistanceRecord::class)
            )
            HealthConnectDataType.SLEEP -> setOf(HealthPermission.getWritePermission(SleepSessionRecord::class))
            HealthConnectDataType.VO2MAX -> setOf(HealthPermission.getWritePermission(Vo2MaxRecord::class))
            HealthConnectDataType.HRV -> setOf(HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class))
            HealthConnectDataType.WEIGHT -> setOf(HealthPermission.getWritePermission(WeightRecord::class))
            HealthConnectDataType.SPO2 -> setOf(HealthPermission.getWritePermission(OxygenSaturationRecord::class))
            HealthConnectDataType.TEMPERATURE -> setOf(
                HealthPermission.getWritePermission(BodyTemperatureRecord::class),
                HealthPermission.getWritePermission(SkinTemperatureRecord::class)
            )
        }
    }


    @SuppressLint("RestrictedApi")
    fun handlePermissionsResult(context: Context, granted: Set<String>): PermissionsResultOutcome {
        val prefs = GBApplication.getPrefs().preferences
        val previouslyGrantedPermissions = prefs.getStringSet(PREF_KEY_LAST_GRANTED_HC_PERMISSIONS, emptySet()) ?: emptySet()

        val currentRelevantGrantedPermissions = granted.intersect(requiredHealthConnectPermissions)

        if (currentRelevantGrantedPermissions.isEmpty()) {
            prefs.edit {
                putStringSet(PREF_KEY_LAST_GRANTED_HC_PERMISSIONS, emptySet())
            }
            LOG.info("All relevant Health Connect permissions are now effectively denied or revoked.")
            return PermissionsResultOutcome(
                success = false,
                healthConnectClient = HealthConnectClientProvider.healthConnectInit(context), // Updated call
                message = context.getString(R.string.health_connect_all_denied),
                messageType = GB.WARN,
                requiresUiRefresh = true,
                startSync = false
            )
        }

        val healthConnectClient = HealthConnectClientProvider.healthConnectInit(context) // Updated call
        if (healthConnectClient == null) {
            return PermissionsResultOutcome(
                success = false,
                healthConnectClient = null,
                message = context.getString(R.string.health_connect_failed_init),
                messageType = GB.ERROR,
                requiresUiRefresh = true
            )
        }

        val revokedPermissions = previouslyGrantedPermissions - currentRelevantGrantedPermissions
        val newlyGrantedPermissions = currentRelevantGrantedPermissions - previouslyGrantedPermissions
        var message: String
        var syncHistoryResetOccurred = false

        if (revokedPermissions.isNotEmpty()) {
            LOG.info("Health Connect permissions revoked for: $revokedPermissions")
            try {
                withDbLock { db ->
                    val distinctDataTypesToReset = revokedPermissions.mapNotNull { getDataTypeForPermission(it) }.toSet()
                    if (distinctDataTypesToReset.isNotEmpty()) {
                        LOG.info("Resetting Health Connect sync history for revoked data types: $distinctDataTypesToReset")
                        for (dataTypeEnumToReset in distinctDataTypesToReset) {
                            db.daoSession.healthConnectSyncStateDao.queryBuilder()
                                .where(HealthConnectSyncStateDao.Properties.DataType.eq(dataTypeEnumToReset.name))
                                .buildDelete().executeDeleteWithoutDetachingEntities()
                        }
                        db.daoSession.clear()
                        LOG.info("Health Connect sync history reset for $distinctDataTypesToReset.")
                        syncHistoryResetOccurred = true
                    }
                }
            } catch (e: Exception) {
                LOG.error("Failed to reset Health Connect sync history for revoked types.", e)
                prefs.edit { putStringSet(PREF_KEY_LAST_GRANTED_HC_PERMISSIONS, currentRelevantGrantedPermissions) }
                return PermissionsResultOutcome(
                    success = true,
                    healthConnectClient = healthConnectClient,
                    message = context.getString(R.string.health_connect_fail_clear_sync_history),
                    messageType = GB.WARN,
                    requiresUiRefresh = true,
                    startSync = true
                )
            }
        }

        prefs.edit {
            putStringSet(PREF_KEY_LAST_GRANTED_HC_PERMISSIONS, currentRelevantGrantedPermissions)
        }

        message = when {
            previouslyGrantedPermissions.isEmpty() && currentRelevantGrantedPermissions.isNotEmpty() ->
                context.getString(R.string.health_connect_all_granted)
            newlyGrantedPermissions.isNotEmpty() && revokedPermissions.isEmpty() ->
                context.getString(R.string.health_connect_additional_granted)
            newlyGrantedPermissions.isEmpty() && revokedPermissions.isNotEmpty() ->
                context.getString(R.string.health_connect_revoked) + if (syncHistoryResetOccurred) context.getString(R.string.health_connect_revoked_sync_history_reset) else ""
            newlyGrantedPermissions.isNotEmpty() && revokedPermissions.isNotEmpty() ->
                context.getString(R.string.health_connect_permission_changed) + if (syncHistoryResetOccurred) context.getString(R.string.health_connect_revoked_sync_history_reset) else ""
            else ->
                context.getString(R.string.health_connect_no_change)
        }
        if (syncHistoryResetOccurred && !message.contains("reset", ignoreCase = true)) {
            message += context.getString(R.string.health_connect_sync_reset)
        }

        LOG.info("Permissions update outcome: $message. Relevant granted permissions: $currentRelevantGrantedPermissions")

        return PermissionsResultOutcome(
            success = true,
            healthConnectClient = healthConnectClient,
            message = message,
            messageType = GB.INFO,
            requiresUiRefresh = true,
            startSync = currentRelevantGrantedPermissions.isNotEmpty()
        )
    }
}
