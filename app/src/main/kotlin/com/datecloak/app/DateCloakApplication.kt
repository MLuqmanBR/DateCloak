package com.datecloak.app

import android.app.Application
import com.datecloak.app.data.AppDatabase
import com.datecloak.app.data.JobRepository
import com.datecloak.app.data.SettingsRepository
import com.datecloak.app.service.ShizukuController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class DateCloakApplication : Application() {
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val database: AppDatabase by lazy { AppDatabase.create(this) }
    val jobRepository: JobRepository by lazy { JobRepository(database.jobDao()) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(this) }
    val shizukuController: ShizukuController by lazy { ShizukuController(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        applicationScope.launch {
            try { jobRepository.recoverInterruptedJobs() } catch (_: Exception) { }
        }
    }

    companion object {
        lateinit var instance: DateCloakApplication
            private set
    }
}
