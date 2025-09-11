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
package nodomain.freeyourgadget.gadgetbridge

import android.util.Log
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler // Assuming DBHandler is in this package

/**
 * Executes the given [block] of code after acquiring the database lock
 * from GBApplication, and ensures the lock is released afterwards.
 *
 * This provides a Kotlin-idiomatic way to safely interact with the database.
 *
 * @param R The return type of the block.
 * @param block The block of code to execute with the [DBHandler].
 * @return The result of the block execution.
 * @throws GBException if the lock cannot be acquired, if the DBHandler is null after acquisition (should not happen with current acquireDB logic),
 * or if the block itself throws a GBException. Other exceptions from the block are wrapped in a GBException.
 */
inline fun <R> withDbLock(block: (DBHandler) -> R): R {
    var dbHandler: DBHandler? = null
    try {
        dbHandler = GBApplication.acquireDB() // Calls the Java static method
        // acquireDB() should throw GBException if it returns null or fails,
        // but an explicit check can be added if defensive programming is paramount.
        // if (dbHandler == null) {
        //     Log.e("withDbLock", "Acquired DBHandler is null, though acquireDB should have thrown.")
        //     throw GBException("Acquired DBHandler is null.")
        // }
        return block(dbHandler)
    } catch (e: GBException) {
        // Logged by acquireDB or could be from the block
        Log.e("withDbLock", "GBException during DB access or in block: ${e.message}")
        throw e // Rethrow the original GBException
    } catch (e: Exception) {
        // Catch any other exceptions from the block
        Log.e("withDbLock", "Exception within withDbLock block: ${e.message}", e)
        // Wrap in GBException to maintain a consistent exception type for database operations
        throw GBException("Operation failed within withDbLock: ${e.message}", e)
    } finally {
        // Only release if dbHandler was successfully acquired.
        // The Java releaseDB() also checks if the current thread holds the lock.
        if (dbHandler != null) {
            GBApplication.releaseDB() // Calls the Java static method
        }
    }
}
