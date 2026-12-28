package org.smartiscan.weather

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.*
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.Uri
import android.provider.Settings
import org.smartiscan.sdk.weather.WeatherContract as Contract
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ConcurrentHashMap

val dbThread = Executors.newSingleThreadExecutor()
val network = Executors.newFixedThreadPool(3)
private val DAILY = Uri.parse(Contract.DAILY_URI)

class WeatherStore private constructor(private val app: Context) : SQLiteOpenHelper(app, "weather.db", null, 1) {
    companion object {
        private var instance: WeatherStore? = null
        @Synchronized fun get(c: Context) = instance ?: WeatherStore(c.applicationContext).also { instance = it }
    }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE cities(id TEXT PRIMARY KEY, name TEXT NOT NULL, code TEXT NOT NULL,
          lat REAL, lon REAL, position INTEGER NOT NULL, active INTEGER DEFAULT 0,
          fetched INTEGER DEFAULT 0, cache TEXT, failures INTEGER DEFAULT 0, retry INTEGER DEFAULT 0)""")
        db.execSQL("INSERT INTO cities(id,name,code,position,active) VALUES('location','','',0,1)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
    private fun notifyReaders() {
        app.contentResolver.notifyChange(listOf(Contract.CURRENT_URI, DAILY), null, 0)
    }
    fun read(all: Boolean = false): State {
        val pages = ArrayList<Page>()
        var index = 0
        val cache = if (all) "cache" else "CASE WHEN active=1 THEN cache END"
        readableDatabase.rawQuery("SELECT id, name, code, lat, lon, active, fetched, $cache FROM cities ORDER BY position", null).use { c ->
            while (c.moveToNext()) {
                if (c.getInt(5) == 1) index = pages.size
                val city = City(c.getString(2), c.getString(1), c.getDouble(3), c.getDouble(4))
                val weather = c.getString(7)?.let { runCatching { WeatherApi.decode(city, it) }.getOrNull() }
                pages += Page(c.getString(0), city, c.getLong(6), weather)
            }
        }
        return State(pages, index, Settings.Secure.getInt(app.contentResolver, UNIT, 1) == 2)
    }
    // Selection, reordering and removal always leave exactly one active page.
    private fun change(edit: (SQLiteDatabase, State) -> Boolean): Boolean {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (!edit(db, read())) return false
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        notifyReaders()
        return true
    }
    fun add(city: City) = change { db, state ->
        val id = city.key.ifEmpty { LOCAL }
        if (state.pages.none { it.id == id }) {
            if (state.pages.size >= 36 || (id != LOCAL && !city.valid)) return@change false
            if (id == LOCAL) db.execSQL("UPDATE cities SET position=position+1")
            db.execSQL("INSERT INTO cities(id,name,code,lat,lon,position) VALUES(?,?,?,?,?,?)",
                arrayOf<Any>(id,city.name,city.key,city.lat,city.lon,if (id == LOCAL) 0 else state.pages.size))
        }
        db.execSQL("UPDATE cities SET active=(id=?)", arrayOf(id))
        true
    }
    fun select(id: String) = change { db, state ->
        if (state.pages.none { it.id == id }) return@change false
        db.execSQL("UPDATE cities SET active=(id=?)", arrayOf(id))
        true
    }
    fun arrange(id: String, target: Int?) = change { db, state ->
        val order = state.pages.map { it.id }.toMutableList()
        if (!order.remove(id) || order.isEmpty()) return@change false
        if (target == null) {
            db.delete("cities", "id=?", arrayOf(id))
            if (state.page.id == id) db.execSQL("UPDATE cities SET active=1 WHERE id=?", arrayOf(order.first()))
        } else {
            if (id == LOCAL) return@change false
            order.add(target.coerceIn(if (LOCAL in order) 1 else 0, order.size), id)
        }
        order.forEachIndexed { i, key -> db.execSQL("UPDATE cities SET position=? WHERE id=?", arrayOf<Any>(i,key)) }
        true
    }
    private val busy = ConcurrentHashMap.newKeySet<String>()
    fun refresh(page: Page, city: City = page.city, manual: Boolean = false): Boolean {
        if (!city.valid || !busy.add(page.id)) return false
        try {
            val db = writableDatabase
            val failures = db.rawQuery("SELECT failures,retry FROM cities WHERE id=?", arrayOf(page.id)).use {
                if (!it.moveToFirst() || (!manual && it.getLong(1) > System.currentTimeMillis())) return false
                it.getInt(0)
            }
            val raw = try {
                WeatherApi.fetch(city).also { WeatherApi.decode(city, it) }
            } catch (_: Exception) {
                val retry = System.currentTimeMillis() + minOf(6 * 3600000L, 60000L shl failures.coerceIn(0,9))
                db.execSQL("UPDATE cities SET failures=failures+1,retry=? WHERE id=?", arrayOf<Any>(retry,page.id))
                return false
            }
            val fetched = System.currentTimeMillis()
            db.execSQL("""UPDATE cities SET code=?,name=?,lat=?,lon=?,cache=?,fetched=?,failures=0,retry=0
                WHERE id=? AND code=?""", arrayOf<Any>(city.key,city.name,city.lat,city.lon,raw,fetched,page.id,page.city.key))
            notifyReaders()
            // Publish the forecast immediately. An older AQI request must never overwrite a newer forecast.
            if (city.source == GLOBAL) {
                val enriched = runCatching { WeatherApi.withAirQuality(city, raw) }.getOrNull()
                if (enriched != null) {
                    val values = ContentValues().apply { put("cache", enriched) }
                    val rows = db.update("cities", values, "id=? AND code=? AND fetched=?",
                        arrayOf(page.id, city.key, fetched.toString()))
                    if (rows > 0) notifyReaders()
                }
            }
            return true
        } finally { busy.remove(page.id) }
    }
    fun schedule() {
        val jobs = app.getSystemService(JobScheduler::class.java) ?: return
        if (jobs.getPendingJob(48) == null) jobs.schedule(JobInfo.Builder(48, ComponentName(app, RefreshJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).setPeriodic(1800000L)
            .setBackoffCriteria(60000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build())
    }
}

class RefreshJob : JobService() {
    private var future: Future<*>? = null
    override fun onStartJob(params: JobParameters): Boolean {
        future = network.submit {
            val store = WeatherStore.get(this)
            val state = store.read()
            for (page in state.pages.sortedByDescending { it.id == state.page.id }) {
                if (Thread.currentThread().isInterrupted) return@submit
                if (System.currentTimeMillis() - page.fetched >= 1500000) store.refresh(page)
            }
            jobFinished(params, false)
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { future?.cancel(true); return true }
}

class WeatherProvider : ContentProvider() {
    private val columns = arrayOf(Contract.COLUMN_WEATHER_CODE, Contract.COLUMN_PUBLISH_TIME,
        Contract.COLUMN_TEMP_CELSIUS, Contract.COLUMN_TEMP_FAHRENHEIT, Contract.COLUMN_AQI, Contract.COLUMN_CITY)
    private val dailyColumns = arrayOf(Contract.COLUMN_DATE, Contract.COLUMN_WEATHER_CODE, Contract.COLUMN_LOW_CELSIUS,
        Contract.COLUMN_HIGH_CELSIUS, Contract.COLUMN_LOW_FAHRENHEIT, Contract.COLUMN_HIGH_FAHRENHEIT, Contract.COLUMN_CITY)
    override fun onCreate() = true
    override fun getType(uri: Uri) = when (uri) {
        Contract.CURRENT_URI -> "vnd.android.cursor.item/vnd.org.smartiscan.weather"
        DAILY -> "vnd.android.cursor.dir/vnd.org.smartiscan.weather.daily"
        else -> null
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): MatrixCursor {
        require((uri == Contract.CURRENT_URI || uri == DAILY) && selection == null && args == null && sort == null)
        val available = if (uri == DAILY) dailyColumns else columns
        val names = projection ?: available
        require(names.size in 1..available.size && names.all { it in available })
        val indices = names.map { available.indexOf(it) }
        val result = MatrixCursor(names, if (uri == DAILY) 5 else 1)
        val page = WeatherStore.get(requireNotNull(context)).read().page
        val r = page.report ?: return result
        if (uri == DAILY) {
            for (day in calendarDays(r.days, r.date)) {
                val values = listOf(day.date.toString(), day.code, day.low, day.high,
                    day.low.degrees(true), day.high.degrees(true), page.name)
                result.addRow(indices.map { values[it] })
            }
        } else {
            val values = listOf(r.code, r.pub, r.temp, r.temp.degrees(true), if (page.city.source == CN) r.aqi ?: -1 else -1, page.name)
            result.addRow(indices.map { values[it] })
        }
        return result
    }
    override fun delete(uri: Uri, s: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, v: ContentValues?, s: String?, args: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun insert(uri: Uri, v: ContentValues?): Uri = throw UnsupportedOperationException()
}
