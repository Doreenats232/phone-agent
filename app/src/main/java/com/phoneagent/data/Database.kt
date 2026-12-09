package com.phoneagent.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** An installed launchable app plus the AI-written description of what it is used for. */
@Entity(tableName = "installed_apps")
data class InstalledAppEntity(
    @PrimaryKey val packageName: String,
    val label: String,
    val description: String = "",
    val category: String = "",
    val described: Boolean = false,
    val installedAt: Long = System.currentTimeMillis()
)

/** Every action the agent or user took, shown on the History screen. */
@Entity(tableName = "action_log")
data class ActionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val source: String,
    val tool: String,
    val args: String,
    val result: String,
    val success: Boolean
)

@Dao
interface AppDao {
    @Query("SELECT * FROM installed_apps ORDER BY label COLLATE NOCASE")
    suspend fun all(): List<InstalledAppEntity>

    @Query("SELECT * FROM installed_apps WHERE described = 0")
    suspend fun undescribed(): List<InstalledAppEntity>

    @Query("SELECT * FROM installed_apps WHERE packageName = :pkg")
    suspend fun byPackage(pkg: String): InstalledAppEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(app: InstalledAppEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(apps: List<InstalledAppEntity>)

    @Query("DELETE FROM installed_apps WHERE packageName = :pkg")
    suspend fun delete(pkg: String)
}

@Dao
interface ActionDao {
    @Insert
    suspend fun insert(entry: ActionLogEntity)

    @Query("SELECT * FROM action_log ORDER BY timestamp DESC LIMIT 500")
    fun flow(): Flow<List<ActionLogEntity>>

    @Query("DELETE FROM action_log")
    suspend fun clear()
}

@Database(entities = [InstalledAppEntity::class, ActionLogEntity::class], version = 1, exportSchema = false)
abstract class AgentDatabase : RoomDatabase() {
    abstract fun apps(): AppDao
    abstract fun actions(): ActionDao

    companion object {
        @Volatile
        private var instance: AgentDatabase? = null

        fun get(context: Context): AgentDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AgentDatabase::class.java,
                    "phoneagent.db"
                ).fallbackToDestructiveMigration().build().also { instance = it }
            }
    }
}
