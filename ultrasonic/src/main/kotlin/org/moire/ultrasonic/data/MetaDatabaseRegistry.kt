package org.moire.ultrasonic.data

import androidx.room.Room
import org.moire.ultrasonic.app.UApp
import timber.log.Timber

/** Owns one Room handle per server for the lifetime of the application process. */
internal class MetaDatabaseRegistry(
    private val open: (Int) -> MetaDatabase = { serverId ->
        Room.databaseBuilder(
            UApp.applicationContext(),
            MetaDatabase::class.java,
            ActiveServerProvider.METADATA_DB + serverId
        )
            .addMigrations(META_MIGRATION_2_3, META_MIGRATION_3_4)
            .fallbackToDestructiveMigrationOnDowngrade(true)
            .build()
    },
    private val deleteFile: (Int) -> Unit = { serverId ->
        UApp.applicationContext().deleteDatabase(ActiveServerProvider.METADATA_DB + serverId)
    }
) {
    private val databases = mutableMapOf<Int, MetaDatabase>()

    @Synchronized
    fun forServer(serverId: Int): MetaDatabase {
        val databaseId = serverId.coerceAtLeast(0)
        return databases.getOrPut(databaseId) {
            Timber.i("Opening metadata database, id:$databaseId")
            open(databaseId)
        }
    }

    @Synchronized
    fun delete(serverId: Int) {
        databases.remove(serverId)?.close()
        deleteFile(serverId)
    }
}
