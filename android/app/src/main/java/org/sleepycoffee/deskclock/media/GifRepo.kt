package org.sleepycoffee.deskclock.media

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Гифка с Мака. Файл называется по sha, чтобы при подключении сказать Маку, что уже есть. */
class GifRepo(private val directory: File) {
    data class GifFile(val sha: String, val name: String, val file: File)

    private val _current = MutableStateFlow(load())
    val current: StateFlow<GifFile?> = _current.asStateFlow()

    @Synchronized
    fun save(sha: String, name: String, bytes: ByteArray) {
        directory.mkdirs()
        val target = File(directory, sha)
        val temporary = File(directory, "$sha.part")
        temporary.writeBytes(bytes)
        if (!temporary.renameTo(target)) {
            temporary.delete()
            return
        }
        File(directory, NAME_FILE).writeText("$sha\n$name")
        directory.listFiles()?.filter { it.name != sha && it.name != NAME_FILE }?.forEach { it.delete() }
        _current.value = GifFile(sha, name, target)
    }

    @Synchronized
    fun clear() {
        directory.listFiles()?.forEach { it.delete() }
        _current.value = null
    }

    private fun load(): GifFile? {
        val lines = File(directory, NAME_FILE).takeIf { it.exists() }?.readLines() ?: return null
        val sha = lines.getOrNull(0)?.trim().orEmpty()
        val file = File(directory, sha)
        return if (sha.isNotEmpty() && file.exists()) GifFile(sha, lines.getOrNull(1) ?: "gif", file) else null
    }

    private companion object {
        const val NAME_FILE = "current.txt"
    }
}
