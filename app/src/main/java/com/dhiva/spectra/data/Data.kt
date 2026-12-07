package com.dhiva.spectra.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.dhiva.spectra.core.*
import kotlinx.coroutines.flow.*
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One table for all saved records; `source` is CELL, WIFI or BLE. */
@Entity(tableName = "observations")
data class Observation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long, val source: String, val name: String?, val ident: String?, val rssi: Int?, val detail: String?,
)

@Dao
interface ObservationDao {
    @Insert suspend fun insert(o: Observation)
    @Insert suspend fun insertAll(o: List<Observation>)
    @Query("SELECT * FROM observations ORDER BY ts DESC LIMIT :limit") fun recent(limit: Int): Flow<List<Observation>>
    @Query("SELECT * FROM observations WHERE source = :s ORDER BY ts DESC LIMIT :limit")
    fun bySource(s: String, limit: Int): Flow<List<Observation>>
    @Query("SELECT * FROM observations ORDER BY ts DESC") suspend fun all(): List<Observation>
    @Query("DELETE FROM observations WHERE ts < :before") suspend fun deleteOlderThan(before: Long): Int
    @Query("DELETE FROM observations") suspend fun deleteAll()
    @Query("SELECT COUNT(*) FROM observations") fun count(): Flow<Int>
}

@Entity(tableName = "floor_plans")
data class FloorPlan(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String, val widthM: Double, val heightM: Double, val createdTs: Long,
)

@Entity(tableName = "heat_points")
data class HeatPoint(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val planId: Long, val x: Double, val y: Double, val rssi: Int, val ssid: String?, val bssid: String?, val ts: Long,
)

@Dao
interface HeatDao {
    @Insert suspend fun insertPlan(p: FloorPlan): Long
    @Query("SELECT * FROM floor_plans ORDER BY createdTs DESC") fun plans(): Flow<List<FloorPlan>>
    @Query("DELETE FROM floor_plans WHERE id = :id") suspend fun deletePlan(id: Long)
    @Query("DELETE FROM heat_points WHERE planId = :id") suspend fun deletePointsOfPlan(id: Long)
    @Insert suspend fun insertPoint(p: HeatPoint)
    @Query("SELECT * FROM heat_points WHERE planId = :id ORDER BY ts") fun points(id: Long): Flow<List<HeatPoint>>
    @Query("DELETE FROM heat_points WHERE id = :id") suspend fun deletePoint(id: Long)
    @Query("DELETE FROM floor_plans") suspend fun deleteAllPlans()
    @Query("DELETE FROM heat_points") suspend fun deleteAllPoints()
}

@Database(entities = [Observation::class, FloorPlan::class, HeatPoint::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): ObservationDao
    abstract fun heat(): HeatDao
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS `floor_plans` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `widthM` REAL NOT NULL, `heightM` REAL NOT NULL, `createdTs` INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS `heat_points` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `planId` INTEGER NOT NULL, `x` REAL NOT NULL, `y` REAL NOT NULL, `rssi` INTEGER NOT NULL, `ssid` TEXT, `bssid` TEXT, `ts` INTEGER NOT NULL)")
    }
}

private val Context.ds: DataStore<Preferences> by preferencesDataStore("settings")

data class Settings(
    val onboarded: Boolean = false, val theme: String = "system", val retentionDays: Int = 30,
    val consentExternal: Boolean = false, val ipCache: String? = null,
)

class SettingsStore(private val ctx: Context) {
    object K {
        val onboarded = booleanPreferencesKey("onboarded")
        val theme = stringPreferencesKey("theme")
        val retention = intPreferencesKey("retention_days")
        val consent = booleanPreferencesKey("consent_external")
        val ipCache = stringPreferencesKey("ip_cache")
    }
    val flow: Flow<Settings> = ctx.ds.data.map {
        Settings(it[K.onboarded] ?: false, it[K.theme] ?: "system", it[K.retention] ?: 30, it[K.consent] ?: false, it[K.ipCache])
    }
    suspend fun <T> set(key: Preferences.Key<T>, v: T) { ctx.ds.edit { it[key] = v } }
    suspend fun clearAll() { ctx.ds.edit { it.clear() } }
}

/** In-memory latest results so the Radar and Security screens only show what real scans produced. */
class ScanHub {
    val wifi = MutableStateFlow<List<WifiObs>>(emptyList())
    val wifiTime = MutableStateFlow<Long?>(null)
    val ble = MutableStateFlow<List<BleObs>>(emptyList())
    val bleTime = MutableStateFlow<Long?>(null)
    val wifiScanning = MutableStateFlow(false)
    val bleScanning = MutableStateFlow(false)
    val cellGen = MutableStateFlow<String?>(null)
    val cellFindings = MutableStateFlow<List<Finding>>(emptyList())
}

object ReportWriter {
    private fun iso(ts: Long) = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date(ts))

    fun esc(v: Any?): String {
        var s = v?.toString() ?: ""
        if (s.isNotEmpty() && s[0] in "=+@") s = "'$s" // neutralise spreadsheet formulas
        return if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    fun csv(list: List<Observation>): String {
        val sb = StringBuilder("timestamp,source,name,id,rssi,detail\n")
        list.forEach { sb.append(listOf(iso(it.ts), it.source, it.name, it.ident, it.rssi, it.detail).joinToString(",") { v -> esc(v) }).append('\n') }
        return sb.toString()
    }

    fun lines(list: List<Observation>): List<String> =
        listOf("DHIVA SPECTRA - scan history", "Generated ${iso(System.currentTimeMillis())}", "Records: ${list.size}", "") +
            list.map { "${iso(it.ts)}  ${it.source}  ${it.name ?: "-"}  ${it.ident ?: "-"}  ${it.rssi ?: "-"} dBm  ${it.detail ?: ""}" }

    fun pdf(lines: List<String>, out: OutputStream) {
        val doc = android.graphics.pdf.PdfDocument()
        val paint = android.graphics.Paint().apply { textSize = 10f }
        var page: android.graphics.pdf.PdfDocument.Page? = null
        var y = 0; var n = 0
        for (line in lines.ifEmpty { listOf("No data") }) {
            if (page == null || y > 800) {
                page?.let { doc.finishPage(it) }
                n++
                page = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, n).create())
                y = 40
            }
            page!!.canvas.drawText(line.take(100), 36f, y.toFloat(), paint)
            y += 14
        }
        page?.let { doc.finishPage(it) }
        doc.writeTo(out); doc.close()
    }
}
