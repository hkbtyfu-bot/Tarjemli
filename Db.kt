package com.tarjemli.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.security.MessageDigest

data class HistoryItem(val id: Long, val src: String, val dst: String, val provider: String, val ts: Long)

/** Persistent translation cache + history. */
class Db private constructor(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "tarjemli.db", null, 1) {

    private var puts = 0

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE cache (k TEXT PRIMARY KEY, v TEXT NOT NULL, ts INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT, src TEXT NOT NULL, dst TEXT NOT NULL, provider TEXT NOT NULL, ts INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS cache")
        db.execSQL("DROP TABLE IF EXISTS history")
        onCreate(db)
    }

    @Synchronized
    fun getCached(key: String): String? {
        readableDatabase.rawQuery("SELECT v FROM cache WHERE k = ?", arrayOf(key)).use { c ->
            return if (c.moveToFirst()) c.getString(0) else null
        }
    }

    @Synchronized
    fun putCached(key: String, value: String) {
        val cv = ContentValues().apply {
            put("k", key)
            put("v", value)
            put("ts", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict("cache", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        puts++
        if (puts % 50 == 0) prune()
    }

    private fun prune() {
        val db = writableDatabase
        db.execSQL("DELETE FROM cache WHERE k NOT IN (SELECT k FROM cache ORDER BY ts DESC LIMIT 3000)")
        db.execSQL("DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY id DESC LIMIT 1000)")
    }

    @Synchronized
    fun addHistory(src: String, dst: String, provider: String) {
        val cv = ContentValues().apply {
            put("src", src)
            put("dst", dst)
            put("provider", provider)
            put("ts", System.currentTimeMillis())
        }
        writableDatabase.insert("history", null, cv)
    }

    @Synchronized
    fun history(limit: Int = 300): List<HistoryItem> {
        val out = ArrayList<HistoryItem>()
        readableDatabase.rawQuery(
            "SELECT id, src, dst, provider, ts FROM history ORDER BY id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(HistoryItem(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4)))
            }
        }
        return out
    }

    @Synchronized
    fun clearHistory() {
        writableDatabase.delete("history", null, null)
    }

    @Synchronized
    fun clearCache() {
        writableDatabase.delete("cache", null, null)
    }

    companion object {
        @Volatile
        private var instance: Db? = null

        fun get(ctx: Context): Db =
            instance ?: synchronized(this) {
                instance ?: Db(ctx.applicationContext).also { instance = it }
            }

        fun cacheKey(provider: String, src: String, tgt: String, text: String): String {
            val md = MessageDigest.getInstance("SHA-256")
            val bytes = md.digest("$provider|$src|$tgt|$text".toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
