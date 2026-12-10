package io.legado.app.help.companion

import io.legado.app.BuildConfig
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.http.okHttpClient
import io.legado.app.ui.book.read.page.entities.TextChapter
import io.legado.app.utils.GSON
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** Private, outbound-only sync used by the companion build. */
object CompanionSync {
    private val lastCurrentSync = AtomicLong(0)
    private val lastShelfSync = AtomicLong(0)
    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val syncExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "companion-sync").apply { isDaemon = true }
    }

    fun chapterReady(book: Book, chapter: TextChapter, readPosition: Int) {
        val now = System.currentTimeMillis()
        if (now - lastCurrentSync.get() < 4_000L) return
        lastCurrentSync.set(now)
        syncExecutor.execute {
            runCatching {
                val content = chapter.paragraphItems
                    .asSequence()
                    .filterNot { it.isImage }
                    .map { it.text.toString().trim() }
                    .filter { it.isNotEmpty() }
                    .joinToString("\n\n")
                    .take(250_000)
                post("/api/sync/current", mapOf(
                    "bookName" to book.name,
                    "author" to book.author,
                    "coverUrl" to book.getDisplayCover(),
                    "chapterTitle" to chapter.title,
                    "chapterIndex" to chapter.chapter.index,
                    "chapterCount" to book.totalChapterNum,
                    "position" to readPosition,
                    "content" to content,
                    "updatedAt" to now,
                ))
                if (now - lastShelfSync.get() > 60_000L) syncBookshelf(now)
            }
        }
    }

    private fun syncBookshelf(now: Long) {
        lastShelfSync.set(now)
        val books = appDb.bookDao.allShelfByOrder.mapNotNull { book ->
            runCatching {
                mapOf(
                    "name" to book.name,
                    "author" to book.author,
                    "coverUrl" to book.getDisplayCover(),
                    "chapterTitle" to book.durChapterTitle,
                    "chapterIndex" to book.durChapterIndex,
                    "chapterCount" to book.totalChapterNum,
                    "position" to book.durChapterPos,
                    "lastReadAt" to book.durChapterTime,
                )
            }.getOrNull()
        }
        post("/api/sync/bookshelf", mapOf("books" to books, "updatedAt" to now))
    }

    private fun post(path: String, value: Any) {
        val request = Request.Builder()
            .url(BuildConfig.COMPANION_URL + path)
            .header("Authorization", "Bearer ${BuildConfig.COMPANION_TOKEN}")
            .post(GSON.toJson(value).toRequestBody(jsonType))
            .build()
        okHttpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = Unit
            override fun onResponse(call: Call, response: Response) { response.close() }
        })
    }
}
