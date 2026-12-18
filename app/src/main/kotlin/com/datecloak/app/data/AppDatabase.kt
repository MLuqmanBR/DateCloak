package com.datecloak.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.datecloak.engine.model.ApplyOptions
import com.datecloak.engine.model.EventJson
import com.datecloak.engine.model.FieldPlan
import com.datecloak.engine.model.FileJob
import com.datecloak.engine.model.FileKind
import com.datecloak.engine.model.FileStatus
import com.datecloak.engine.model.Job
import com.datecloak.engine.model.JobState
import com.datecloak.engine.model.PlanWarning
import com.datecloak.engine.model.TargetMoment
import com.datecloak.engine.model.VerifyReport
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString

@Entity(tableName = "jobs")
data class JobEntity(
    @PrimaryKey val id: String,
    val targetEpoch: Long,
    val zoneId: String,
    val state: JobState,
    val total: Int,
    val done: Int,
    val succeeded: Int,
    val failed: Int,
    val warningCount: Int,
    val optionsJson: String,
    val message: String? = null,
    val createdAt: Long,
    val finishedAt: Long? = null,
    val mixedTargets: Boolean = false,
)

@Entity(
    tableName = "job_items",
    indices = [Index("jobId"), Index("jobId", "position")],
)
data class JobItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val jobId: String,
    val position: Int,
    val path: String,
    val name: String,
    val kind: FileKind,
    val engineId: String,
    val status: FileStatus,
    val fieldsJson: String = "[]",
    val warningsJson: String = "[]",
    val message: String? = null,
    val verifyJson: String? = null,
    val targetEpoch: Long = 0L,
    val zoneId: String = "",
)

@Dao
interface JobDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertJob(job: JobEntity)

    @Update
    suspend fun updateJob(job: JobEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<JobItemEntity>)

    @Query("UPDATE job_items SET status = :status, message = :message, fieldsJson = :fieldsJson, warningsJson = :warningsJson, verifyJson = :verifyJson WHERE jobId = :jobId AND path = :path")
    suspend fun updateItem(
        jobId: String,
        path: String,
        status: FileStatus,
        message: String?,
        fieldsJson: String,
        warningsJson: String,
        verifyJson: String?,
    )

    @Query("SELECT * FROM jobs ORDER BY createdAt DESC LIMIT 200")
    fun observeJobs(): Flow<List<JobEntity>>

    @Query("SELECT * FROM jobs WHERE id = :id")
    suspend fun getJob(id: String): JobEntity?

    @Query("SELECT * FROM jobs WHERE id = :id")
    fun observeJob(id: String): Flow<JobEntity?>

    @Query("SELECT * FROM job_items WHERE jobId = :jobId ORDER BY position")
    fun observeItems(jobId: String): Flow<List<JobItemEntity>>

    @Query("SELECT * FROM job_items WHERE jobId = :jobId ORDER BY position")
    suspend fun getItems(jobId: String): List<JobItemEntity>

    @Query("UPDATE job_items SET status = 'SKIPPED', message = 'Interrupted by app restart' WHERE status IN ('PENDING', 'READY', 'WARNING') AND jobId IN (SELECT id FROM jobs WHERE state = 'RUNNING')")
    suspend fun markInterruptedItems()

    @Query("UPDATE jobs SET state = 'FAILED', message = 'Interrupted by app restart', finishedAt = :now WHERE state = 'RUNNING'")
    suspend fun markInterruptedJobs(now: Long)

    @Query("DELETE FROM job_items WHERE jobId IN (:jobIds)")
    suspend fun deleteItemsForJobs(jobIds: List<String>)

    @Query("DELETE FROM jobs WHERE id IN (:jobIds)")
    suspend fun deleteJobs(jobIds: List<String>)

    @Transaction
    suspend fun deleteJobsWithItems(jobIds: List<String>) {
        deleteItemsForJobs(jobIds)
        deleteJobs(jobIds)
    }

    @Query("DELETE FROM job_items WHERE jobId IN (SELECT id FROM jobs ORDER BY createdAt DESC LIMIT -1 OFFSET 200)")
    suspend fun pruneItems()

    @Query("DELETE FROM jobs WHERE id IN (SELECT id FROM jobs ORDER BY createdAt DESC LIMIT -1 OFFSET 200)")
    suspend fun pruneJobs()
}

@Database(entities = [JobEntity::class, JobItemEntity::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun jobDao(): JobDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE jobs ADD COLUMN mixedTargets INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE job_items ADD COLUMN targetEpoch INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE job_items ADD COLUMN zoneId TEXT NOT NULL DEFAULT ''")
            }
        }

        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "datecloak.db")
                .addMigrations(MIGRATION_1_2)
                .fallbackToDestructiveMigration()
                .build()
    }
}

class JobRepository(private val dao: JobDao) {
    fun observeJobs(): Flow<List<JobEntity>> = dao.observeJobs()
    fun observeJob(id: String): Flow<JobEntity?> = dao.observeJob(id)
    fun observeItems(jobId: String): Flow<List<JobItemEntity>> = dao.observeItems(jobId)
    suspend fun job(id: String): JobEntity? = dao.getJob(id)
    suspend fun items(jobId: String): List<JobItemEntity> = dao.getItems(jobId)

    suspend fun createJob(
        id: String,
        target: TargetMoment,
        options: ApplyOptions,
        files: List<FileJob>,
        state: JobState = JobState.PREVIEWED,
        message: String? = null,
        targets: Map<String, TargetMoment> = emptyMap(),
    ): JobEntity {
        val effective = files.associate { f -> f.path to (targets[f.path] ?: target) }
        val first = effective.values.firstOrNull() ?: target
        val mixed = effective.values.map { it.epochSeconds to it.zoneId }.distinct().size > 1
        val job = JobEntity(
            id = id,
            targetEpoch = first.epochSeconds,
            zoneId = first.zoneId,
            state = state,
            total = files.size,
            done = 0,
            succeeded = 0,
            failed = 0,
            warningCount = files.sumOf { it.warnings.count { w -> !w.blocking } },
            optionsJson = EventJson.encode(options),
            message = message,
            createdAt = System.currentTimeMillis(),
            finishedAt = null,
            mixedTargets = mixed,
        )
        dao.insertJob(job)
        dao.insertItems(files.mapIndexed { index, f ->
            val t = effective[f.path] ?: target
            JobItemEntity(
                jobId = id,
                position = index,
                path = f.path,
                name = f.name,
                kind = f.kind,
                engineId = f.engineId,
                status = f.status,
                fieldsJson = EventJson.encode(f.fields),
                warningsJson = EventJson.encode(f.warnings),
                message = f.message,
                verifyJson = null,
                targetEpoch = t.epochSeconds,
                zoneId = t.zoneId,
            )
        })
        dao.pruneItems()
        dao.pruneJobs()
        return job
    }

    suspend fun updateJob(job: JobEntity) = dao.updateJob(job)

    suspend fun deleteJobs(ids: Set<String>) {
        if (ids.isEmpty()) return
        dao.deleteJobsWithItems(ids.toList())
    }

    suspend fun recoverInterruptedJobs() {
        dao.markInterruptedItems()
        dao.markInterruptedJobs(System.currentTimeMillis())
    }

    suspend fun updateItemResult(jobId: String, path: String, status: FileStatus, message: String?, verify: VerifyReport?) {
        val item = dao.getItems(jobId).firstOrNull { it.path == path }
        dao.updateItem(
            jobId = jobId,
            path = path,
            status = status,
            message = message,
            fieldsJson = item?.fieldsJson ?: "[]",
            warningsJson = item?.warningsJson ?: "[]",
            verifyJson = verify?.let { EventJson.encode(it) },
        )
    }

    suspend fun updateItemSelection(jobId: String, path: String, status: FileStatus) {
        val item = dao.getItems(jobId).firstOrNull { it.path == path } ?: return
        dao.updateItem(jobId, path, status, item.message, item.fieldsJson, item.warningsJson, item.verifyJson)
    }

    companion object {
        fun fieldsFrom(json: String): List<FieldPlan> = try {
            EventJson.decode<List<FieldPlan>>(json)
        } catch (_: Exception) { emptyList() }

        fun warningsFrom(json: String): List<PlanWarning> = try {
            EventJson.decode<List<PlanWarning>>(json)
        } catch (_: Exception) { emptyList() }

        fun optionsFrom(json: String): ApplyOptions = try {
            EventJson.decode<ApplyOptions>(json)
        } catch (_: Exception) { ApplyOptions() }

        fun verifyFrom(json: String?): VerifyReport? = try {
            json?.let { EventJson.decode<VerifyReport>(it) }
        } catch (_: Exception) { null }

        fun toFileJob(item: JobItemEntity): FileJob = FileJob(
            path = item.path,
            name = item.name,
            kind = item.kind,
            engineId = item.engineId,
            status = item.status,
            fields = fieldsFrom(item.fieldsJson),
            warnings = warningsFrom(item.warningsJson),
            message = item.message,
        )

        fun targetOf(job: JobEntity): TargetMoment = TargetMoment(job.targetEpoch, job.zoneId)
        fun targetOf(item: JobItemEntity): TargetMoment =
            if (item.targetEpoch > 0L && item.zoneId.isNotBlank()) TargetMoment(item.targetEpoch, item.zoneId)
            else TargetMoment(0L, "UTC")
    }
}
