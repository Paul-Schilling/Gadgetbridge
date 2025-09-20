package nodomain.freeyourgadget.gadgetbridge.activities.preferences

import androidx.health.connect.client.HealthConnectClient
import org.slf4j.LoggerFactory

private val LOG = LoggerFactory.getLogger(HealthConnectPreferencesActivity::class.java)

/**
 * Helper suspend function to get granted Health Connect permissions.
 *
 * @param client The HealthConnectClient instance.
 * @return A Set of permission strings if successful, or null if an error occurs.
 */
suspend fun getGrantedHealthConnectPermissions(client: HealthConnectClient): Set<String>? {
    return try {
        client.permissionController.getGrantedPermissions()
    } catch (e: Exception) {
        LOG.error("Error getting Health Connect permissions in Kotlin helper", e)
        null // Return null to indicate an error
    }
}
