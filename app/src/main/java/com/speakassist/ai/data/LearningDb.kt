package com.speakassist.ai.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.speakassist.core.Language
import com.speakassist.core.Recall
import com.speakassist.core.Srs
import com.speakassist.core.SrsState
import com.speakassist.core.TextTools
import com.speakassist.core.Turn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

data class Phrase(val id: Long, val text: String, val meaning: String, val srs: SrsState, val practiced: Int)
data class Difficulty(val word: String, val misses: Int, val total: Int)
data class HistoryItem(val sessionAt: Long, val speaker: String, val text: String, val translation: String)
data class Progress(val phrases: Int, val due: Int, val learned: Int, val reviews: Int, val goodRate: Int, val minutes: Long)

/** Aprendizaje local. Quien llama debe comprobar antes la autorización del usuario. */
class LearningDb(context: Context, name: String? = "learning.db") : SQLiteOpenHelper(context, name, null, 2) {
    private val _version = MutableStateFlow(0)
    /** Cambia con cada escritura para que la interfaz vuelva a consultar. */
    val version: StateFlow<Int> = _version

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE phrase(id INTEGER PRIMARY KEY, text TEXT NOT NULL, norm TEXT NOT NULL UNIQUE, meaning TEXT NOT NULL, reps INTEGER NOT NULL DEFAULT 0, interval REAL NOT NULL DEFAULT 0, ease REAL NOT NULL DEFAULT 2.5, due INTEGER NOT NULL DEFAULT 0, lapses INTEGER NOT NULL DEFAULT 0, practiced INTEGER NOT NULL DEFAULT 0, created INTEGER NOT NULL, language TEXT NOT NULL DEFAULT 'EN')")
        db.execSQL("CREATE TABLE review(id INTEGER PRIMARY KEY, phrase INTEGER NOT NULL REFERENCES phrase(id) ON DELETE CASCADE, at INTEGER NOT NULL, recall TEXT NOT NULL)")
        db.execSQL("CREATE TABLE word(word TEXT PRIMARY KEY, seen INTEGER NOT NULL DEFAULT 0, missed INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE practice(id INTEGER PRIMARY KEY, at INTEGER NOT NULL, ms INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE history(id INTEGER PRIMARY KEY, session INTEGER NOT NULL, speaker TEXT NOT NULL, text TEXT NOT NULL, translation TEXT NOT NULL)")
    }

    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    /** Hasta la versión 1 solo se aprendía inglés: las frases existentes conservan ese idioma. */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE phrase ADD COLUMN language TEXT NOT NULL DEFAULT 'EN'")
    }

    private fun changed() = _version.update { it + 1 }

    /** Guarda la frase o, si ya existe, suma una práctica. */
    fun savePhrase(text: String, meaning: String, practiced: Boolean, language: Language = Language.EN) {
        val norm = TextTools.normalize(text)
        if (norm.isEmpty()) return
        writableDatabase.run {
            insertWithOnConflict("phrase", null, ContentValues().apply {
                put("text", text.trim()); put("norm", norm); put("meaning", meaning.trim()); put("created", System.currentTimeMillis()); put("language", language.name)
            }, SQLiteDatabase.CONFLICT_IGNORE)
            if (practiced) execSQL("UPDATE phrase SET practiced = practiced + 1 WHERE norm = ?", arrayOf(norm))
        }
        changed()
    }

    fun deletePhrase(id: Long) { writableDatabase.delete("phrase", "id=?", arrayOf("$id")); changed() }

    fun phrases(language: Language = Language.EN): List<Phrase> = query("SELECT * FROM phrase WHERE language = ? ORDER BY created DESC LIMIT 500", language.name) { it.phrase() }
    fun due(now: Long = System.currentTimeMillis(), language: Language = Language.EN): List<Phrase> =
        query("SELECT * FROM phrase WHERE due <= CAST(? AS INTEGER) AND language = ? ORDER BY due LIMIT 30", "$now", language.name) { it.phrase() }

    fun review(p: Phrase, r: Recall, now: Long = System.currentTimeMillis()) {
        val s = Srs.review(p.srs, r, now)
        writableDatabase.run {
            update("phrase", ContentValues().apply {
                put("reps", s.repetitions); put("interval", s.intervalDays); put("ease", s.ease); put("due", s.dueAt); put("lapses", s.lapses)
            }, "id=?", arrayOf("${p.id}"))
            insert("review", null, ContentValues().apply { put("phrase", p.id); put("at", now); put("recall", r.name) })
        }
        changed()
    }

    fun recentRecalls(n: Int = 20): List<Recall> = query("SELECT recall FROM review ORDER BY id DESC LIMIT ?", "$n") { Recall.valueOf(it.getString(0)) }

    /** Resultado de una práctica de pronunciación: palabras que el reconocedor entendió o no. */
    fun recordWords(matches: List<TextTools.WordMatch>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            matches.forEach { m ->
                val w = TextTools.normalize(m.word)
                if (w.isEmpty()) return@forEach
                db.execSQL("INSERT INTO word(word, seen, missed) VALUES(?,1,?) ON CONFLICT(word) DO UPDATE SET seen = seen + 1, missed = missed + excluded.missed", arrayOf<Any>(w, if (m.recognized) 0 else 1))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        changed()
    }

    fun vocabulary(): List<Difficulty> = query("SELECT word, missed, seen FROM word ORDER BY seen DESC LIMIT 200") { Difficulty(it.getString(0), it.getInt(1), it.getInt(2)) }
    fun difficulties(): List<Difficulty> = query("SELECT word, missed, seen FROM word WHERE missed > 0 ORDER BY missed DESC LIMIT 20") { Difficulty(it.getString(0), it.getInt(1), it.getInt(2)) }

    fun recordPractice(ms: Long) {
        writableDatabase.insert("practice", null, ContentValues().apply { put("at", System.currentTimeMillis()); put("ms", ms) }); changed()
    }

    fun progress(now: Long = System.currentTimeMillis()): Progress {
        fun n(sql: String, vararg a: String) = query(sql, *a) { it.getLong(0) }.first()
        val reviews = n("SELECT COUNT(*) FROM review")
        val good = n("SELECT COUNT(*) FROM review WHERE recall = 'GOOD'")
        return Progress(
            n("SELECT COUNT(*) FROM phrase").toInt(), n("SELECT COUNT(*) FROM phrase WHERE due <= ?", "$now").toInt(),
            n("SELECT COUNT(*) FROM phrase WHERE interval >= 21").toInt(), reviews.toInt(),
            if (reviews == 0L) 0 else (good * 100 / reviews).toInt(), n("SELECT COALESCE(SUM(ms),0) FROM practice") / 60_000,
        )
    }

    fun saveHistory(sessionAt: Long, turns: List<Turn>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            turns.forEach { t ->
                db.insert("history", null, ContentValues().apply { put("session", sessionAt); put("speaker", t.speaker.name); put("text", t.text); put("translation", t.translation) })
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        changed()
    }

    fun history(): List<HistoryItem> = query("SELECT session, speaker, text, translation FROM history ORDER BY session DESC, id LIMIT 500") {
        HistoryItem(it.getLong(0), it.getString(1), it.getString(2), it.getString(3))
    }

    fun eraseHistory() { writableDatabase.delete("history", null, null); compact() }

    fun eraseAll() {
        writableDatabase.run { listOf("review", "phrase", "word", "practice", "history").forEach { delete(it, null, null) } }
        compact()
    }

    /** VACUUM reescribe el archivo: el texto borrado no queda en páginas libres. */
    private fun compact() { writableDatabase.execSQL("VACUUM"); changed() }

    private fun Cursor.phrase() = Phrase(
        getLong(getColumnIndexOrThrow("id")), getString(getColumnIndexOrThrow("text")), getString(getColumnIndexOrThrow("meaning")),
        SrsState(getInt(getColumnIndexOrThrow("reps")), getDouble(getColumnIndexOrThrow("interval")), getDouble(getColumnIndexOrThrow("ease")), getLong(getColumnIndexOrThrow("due")), getInt(getColumnIndexOrThrow("lapses"))),
        getInt(getColumnIndexOrThrow("practiced")),
    )

    private fun <T> query(sql: String, vararg args: String, map: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(map(c)) } }
}
