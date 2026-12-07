package com.dhiva.spectra

import android.app.Application
import androidx.room.Room
import com.dhiva.spectra.data.*

class DhivaApp : Application() {
    val container by lazy { AppContainer(this) }
}

class AppContainer(app: Application) {
    val db: AppDatabase = Room.databaseBuilder(app, AppDatabase::class.java, "dhiva.db").addMigrations(MIGRATION_1_2).build()
    val settings = SettingsStore(app)
    val hub = ScanHub()
}
