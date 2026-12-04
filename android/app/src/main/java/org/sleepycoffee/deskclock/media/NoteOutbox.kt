package org.sleepycoffee.deskclock.media

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Голосовые заметки, ещё не подтверждённые Маком. Каждая — пара файлов `<id>.m4a` + `<id>.txt`
 * (время создания и длина). Удаляется только по `noteSaved`, поэтому обрыв связи ничего не теряет.
 */
class NoteOutbox(private val directory: File) {
    data class Note(val id: String, val created: Long, val seconds: Double, val audio: File)

    private val _pending = MutableStateFlow(scan())
    val pending: StateFlow<List<Note>> = _pending.asStateFlow()

    fun audioFile(id: String): File {
        directory.mkdirs()
        return File(directory, "$id.m4a")
    }

    @Synchronized
    fun add(id: String, created: Long, seconds: Double) {
        File(directory, "$id.txt").writeText("$created\n$seconds")
        _pending.value = scan()
    }

    @Synchronized
    fun remove(id: String) {
        File(directory, "$id.m4a").delete()
        File(directory, "$id.txt").delete()
        _pending.value = scan()
    }

    private fun scan(): List<Note> =
        directory.listFiles { file -> file.extension == "txt" }.orEmpty().mapNotNull { meta ->
            val id = meta.nameWithoutExtension
            val audio = File(directory, "$id.m4a")
            val lines = meta.readLines()
            val created = lines.getOrNull(0)?.toLongOrNull()
            if (!audio.exists() || created == null) return@mapNotNull null
            Note(id, created, lines.getOrNull(1)?.toDoubleOrNull() ?: 0.0, audio)
        }.sortedBy { it.created }
}
