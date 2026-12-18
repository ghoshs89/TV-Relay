package dev.relay.tv.data

import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Writes small files off the caller's thread, one at a time and in the order asked. For each file only the newest
 * text is written: a save that a later one has replaced before its turn is skipped. Each write goes to its own
 * temporary file and is then renamed over the target, so a reader never sees half a file. Null text deletes it.
 */
class LatestFileWriter(
    private val executor: Executor = Executors.newSingleThreadExecutor { r -> Thread(r, "relay-latest-writer").apply { isDaemon = true } },
    private val onError: (Throwable) -> Unit = {},
) {
    private val generations = HashMap<String, Long>()
    private var counter = 0L

    fun submit(file: File, text: String?) {
        val gen = synchronized(generations) { (++counter).also { generations[file.path] = it } }
        executor.execute {
            if (synchronized(generations) { generations[file.path] } != gen) return@execute
            try {
                if (text == null) {
                    file.delete()
                } else {
                    file.parentFile?.mkdirs()
                    val tmp = File(file.parentFile, "${file.name}.$gen.tmp")
                    try {
                        tmp.writeText(text)
                        if (!tmp.renameTo(file)) {
                            file.delete()
                            if (!tmp.renameTo(file)) throw java.io.IOException("Couldn't replace ${file.name}")
                        }
                    } finally {
                        tmp.delete()
                    }
                }
            } catch (e: Exception) {
                onError(e)
            }
        }
    }
}
